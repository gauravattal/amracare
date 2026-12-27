package in.amracare.ipd;

import in.amracare.documents.DischargeSheet;
import in.amracare.documents.DocumentTemplate;
import in.amracare.documents.Documents;
import in.amracare.documents.RenderedDocument;
import in.amracare.notification.NotificationRequest;
import in.amracare.notification.Notifications;
import in.amracare.shared.Lang;
import in.amracare.support.DatabaseIT;
import in.amracare.support.TestClock;
import in.amracare.support.TestData;
import in.amracare.support.TestTokens;
import in.amracare.tenancy.TenantScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.doAnswer;

/** DEV-073 done-when: EC-47 to EC-49 pass (handbook 9ax): a query with a deadline and its reminder, a partial settlement with deductions, a rejection with its reason. */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class ClaimTrackerIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired TestClock.Settable clock;
    @Autowired BedChargeJob job;
    @Autowired in.amracare.numbering.NumberSeries numbers;
    @Autowired org.springframework.context.ApplicationContext context;
    @MockitoSpyBean Documents documents;
    final HttpClient http = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    static final String A = TestData.FACILITY_A.toString();
    final String run = UUID.randomUUID().toString().substring(0, 6).toUpperCase(Locale.ROOT);
    static JdbcClient app;
    static int n;

    @BeforeEach void setUp() throws Exception {
        TestData.ensureSeeded();
        for (var s : Map.of("mrn", "TA1", "mrn-temp", "TT1").entrySet()) {
            try { numbers.configure(TestData.TENANT_A, TestData.FACILITY_A, s.getKey(), s.getValue()); }
            catch (in.amracare.shared.UserError e) { if (!e.code().equals("series-exists")) throw e; }
        }
        if (app == null) app = JdbcClient.create(new SingleConnectionDataSource(DatabaseIT.jdbcUrl(), "amracare_app", "amracare", true));
        app.sql("SELECT set_config('app.tenant_id', ?, false)").param(TestData.TENANT_A.toString()).query(String.class).single();
        clock.setIst(LocalDateTime.of(2027, 10, 1, 9, 0));
        int v = ok(send("GET", "/api/ipd-settings", "ajay.admin", null)).body().get("version").asInt();
        ok(send("PUT", "/api/ipd-settings", "ajay.admin", Map.of("bedDayRule", "CALENDAR_DAY", "minStayHours", 6, "version", v)));
        doAnswer(i -> new RenderedDocument("%PDF-1.7 stand-in".getBytes(StandardCharsets.US_ASCII), "discharge", i.getArgument(1), ((Lang) i.getArgument(2)).code(), "x"))
            .when(documents).render(eq(DocumentTemplate.DISCHARGE), anyInt(), any(Lang.class), any(DischargeSheet.class));
    }
    @AfterEach void tearDown() { clock.reset(); }

    record Res(int status, JsonNode body, String raw) {}
    Res send(String method, String path, String token, Object body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "application/json")
            .header("Authorization", "Bearer " + token).header("X-Facility-Id", A);
        if (!method.equals("GET")) b.header("Idempotency-Key", "k-" + UUID.randomUUID());
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        var r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        JsonNode node = r.headers().firstValue("Content-Type").orElse("").contains("json") && !r.body().isBlank() ? json.readTree(r.body()) : null;
        return new Res(r.statusCode(), node, r.body());
    }
    Res ok(Res r) { assertThat(r.status()).as(r.raw()).isBetween(200, 204); return r; }
    static String id(JsonNode x) { return x.get("id").asString(); }

    record Stay(String admission, String patient, String cls) {}
    Stay admit(String name) throws Exception {
        String item = id(ok(send("POST", "/api/charge-items", "ajay.admin", Map.of("code", "FB" + run + (++n), "name", "Final bed " + run + n, "kind", "ROOM", "price", "1500", "taxCategory", "EXEMPT"))).body());
        String cls = id(ok(send("POST", "/api/bed-classes", "ajay.admin", Map.of("name", "Fin " + run + n, "chargeItemId", item))).body());
        String w = id(ok(send("POST", "/api/wards", "ajay.admin", Map.of("name", "Final ward " + run + n, "kind", "GENERAL"))).body());
        String bed = id(ok(send("POST", "/api/wards/" + w + "/beds", "ajay.admin", Map.of("bedClassId", cls, "codes", List.of("F1")))).body().get("beds").get(0));
        String doc = id(ok(send("POST", "/api/doctors", "ajay.admin", Map.of("fullName", "Dr. Final " + run + n, "specialty", "General Medicine"))).body());
        String p = id(ok(send("POST", "/api/patients", "rita.reception", Map.of("fullName", name + " " + run, "sex", "FEMALE", "ageYears", 52,
            "phone", "98079" + String.format("%05d", (System.nanoTime() / 1000 + n) % 100000), "confirmedNew", true))).body());
        String adm = id(ok(send("POST", "/api/admissions", "rita.reception", Map.of("patientId", p, "bedId", bed, "doctorId", doc, "reason", "Fever"))).body());
        return new Stay(adm, p, cls);
    }
    void discharge(String adm, String at) throws Exception {
        var body = Map.<String, Object>of("diagnosis", "Dengue fever", "courseInHospital", "IV fluids, platelets watched", "conditionAtDischarge", "Stable",
            "advice", "Rest, fluids, review in a week");
        ok(send("POST", "/api/admissions/" + adm + "/discharge/sign", "dev.doctor", Map.of("type", "NORMAL", "body", body, "dischargedAt", at, "version", 0)));
    }
    /** DEV-071: tick every paper and send the request, so an answer can be recorded. */
    void ready(String adm, String amount) throws Exception {
        var pa = ok(send("GET", "/api/admissions/" + adm + "/preauth", "bina.billing", null)).body();
        for (var d : pa.get("documents"))
            if (!d.get("received").asBoolean()) ok(send("POST", "/api/admissions/" + adm + "/preauth/documents/" + id(d), "bina.billing", Map.of("received", true)));
        ok(send("POST", "/api/admissions/" + adm + "/preauth/requests", "bina.billing", Map.of("requestedRupees", amount)));
    }
    JsonNode fb(String adm) throws Exception { return ok(send("GET", "/api/admissions/" + adm + "/final-bill", "bina.billing", null)).body(); }
    String payer(String name) throws Exception { return id(ok(send("POST", "/api/payers", "bina.billing", Map.of("name", name + " " + run, "kind", "INSURER"))).body()); }

    /** A discharged stay with a final bill: three bed days (₹4,500), the payer's approval and a ₹5,000 deposit. Returns the bill id. */
    String finalBill(Stay s, String payer, String approve, int day) throws Exception {
        ok(send("POST", "/api/patients/" + s.patient() + "/advances/cash", "bina.billing", Map.of("amount", "5000")));
        ok(send("POST", "/api/admissions/" + s.admission() + "/preauth", "bina.billing", Map.of("payerId", payer, "policyNumber", "P-" + run + day)));
        ready(s.admission(), approve);
        ok(send("POST", "/api/admissions/" + s.admission() + "/preauth/decisions", "bina.billing", Map.of("status", "APPROVED", "approvedRupees", approve, "reference", "AL")));
        for (int d = day + 1; d <= day + 2; d++) { clock.setIst(LocalDateTime.of(2027, 10, d, 0, 5)); job.runFor(TestData.TENANT_A); }
        clock.setIst(LocalDateTime.of(2027, 10, day + 2, 11, 0));
        discharge(s.admission(), java.time.LocalDateTime.of(2027, 10, day + 2, 10, 0).atZone(java.time.ZoneId.of("Asia/Kolkata")).toInstant().toString());
        var f = ok(send("POST", "/api/admissions/" + s.admission() + "/final-bill", "bina.billing", null)).body();
        f = ok(send("POST", "/api/admissions/" + s.admission() + "/final-bill/finalise", "bina.billing",
            Map.of("version", f.get("bill").get("version").asInt(), "payerShare", f.get("payerShare").asString()))).body();
        return id(f.get("bill"));
    }
    Res claim(String id, String path, String token, Object body) throws Exception { return send("POST", "/api/claims/" + id + path, token, body); }
    static JdbcClient msgs;   // reads hospital A's queued messages
    long reminders() {
        if (msgs == null) {   // the app role, scoped to hospital A for the whole connection (notification_message has RLS)
            msgs = JdbcClient.create(new SingleConnectionDataSource(DatabaseIT.jdbcUrl(), "amracare_app", "amracare", true));
            msgs.sql("SELECT set_config('app.tenant_id', ?, false)").param(TestData.TENANT_A.toString()).query(String.class).single();
        }
        return msgs.sql("SELECT count(*) FROM notification_message WHERE template_code = 'claims.query_due'").query(Long.class).single();
    }

    @Test void queriesSettlementsWithDeductionsAndAWriteOffApprovedByAnother() throws Exception {
        String star = payer("Star Health");
        Stay s = admit("Mohan Ingle");
        String bill = finalBill(s, star, "4000", 1);
        assertThat(ok(send("GET", "/api/claims/to-file", "bina.billing", null)).body().findValuesAsString("billId")).contains(bill);
        assertThat(send("POST", "/api/claims", "rita.reception", Map.of("billId", bill)).status()).isEqualTo(403);
        var c = ok(send("POST", "/api/claims", "bina.billing", Map.of("billId", bill))).body();
        String id = id(c);
        assertThat(c.get("status").asString()).isEqualTo("TO_SUBMIT");
        assertThat(c.get("claimed").asString()).isEqualTo("4000.00");
        assertThat(send("POST", "/api/claims", "bina.billing", Map.of("billId", bill)).raw()).contains("claim-exists");
        assertThat(claim(id, "/queries", "bina.billing", Map.of("question", "x", "receivedOn", "2027-10-03", "dueOn", "2027-10-06")).raw()).contains("claim-not-submitted");
        c = ok(claim(id, "/submit", "bina.billing", Map.of("claimNumber", "CL-" + run, "submittedOn", "2027-10-03"))).body();
        assertThat(c.get("status").asString()).isEqualTo("SUBMITTED");
        assertThat(claim(id, "/submit", "bina.billing", Map.of("claimNumber", "CL-2", "submittedOn", "2027-10-03")).raw()).contains("claim-submitted");

        // EC-47: a query with a deadline; reminded once, two days before
        ok(send("PUT", "/api/claims/settings", "bina.billing", Map.of("reminderName", "Bina Bhagat", "reminderPhone", "9876500011", "reminderLang", "en",
            "remindDays", 2, "version", 0)));
        assertThat(claim(id, "/queries", "bina.billing", Map.of("question", "Send the ICU notes", "receivedOn", "2027-10-03", "dueOn", "2027-10-02")).raw()).contains("bad-due");
        c = ok(claim(id, "/queries", "bina.billing", Map.of("question", "Send the indoor case papers", "receivedOn", "2027-10-03", "dueOn", "2027-10-06"))).body();
        assertThat(c.get("status").asString()).isEqualTo("QUERY");
        var due = ok(send("GET", "/api/claims/queries-due", "bina.billing", null)).body();
        assertThat(due.get(0).get("daysLeft").asInt()).isEqualTo(3);
        String queryId = due.get(0).get("queryId").asString();
        var reminder = context.getBean(Class.forName("in.amracare.claims.ClaimReminderJob"));
        var runFor = reminder.getClass().getDeclaredMethod("runFor", UUID.class);
        runFor.setAccessible(true);
        long before = reminders();
        runFor.invoke(reminder, TestData.TENANT_A);
        assertThat(reminders()).isEqualTo(before);                        // three days left: not yet
        clock.setIst(LocalDateTime.of(2027, 10, 4, 9, 0));
        runFor.invoke(reminder, TestData.TENANT_A);
        assertThat(reminders()).isEqualTo(before + 1);
        runFor.invoke(reminder, TestData.TENANT_A);
        assertThat(reminders()).isEqualTo(before + 1);                    // once per query
        assertThat(msgs.sql("SELECT params::text FROM notification_message WHERE template_code = 'claims.query_due' ORDER BY created_at DESC LIMIT 1").query(String.class).single())
            .contains("CL-" + run).contains("06-10-2027").doesNotContain("Mohan");
        assertThat(claim(id, "/settlements", "bina.billing", Map.of("paid", "100", "paidOn", "2027-10-04", "deductions", List.of())).raw()).contains("query-open");
        c = ok(claim(id, "/queries/" + queryId + "/answer", "bina.billing", Map.of("answer", "Case papers sent by courier", "sentOn", "2027-10-04"))).body();
        assertThat(c.get("status").asString()).isEqualTo("SUBMITTED");
        assertThat(ok(send("GET", "/api/claims/queries-due", "bina.billing", null)).body().findValuesAsString("queryId")).doesNotContain(queryId);

        // an enhancement, at most the bill
        assertThat(claim(id, "/enhance", "bina.billing", Map.of("newTotal", "4600", "sentOn", "2027-10-04")).raw()).contains("enhance-too-much");
        c = ok(claim(id, "/enhance", "bina.billing", Map.of("newTotal", "4200", "sentOn", "2027-10-04", "note", "ICU day added"))).body();
        assertThat(c.get("claimed").asString()).isEqualTo("4200.00");

        // EC-48: a partial settlement with deduction lines and reasons
        assertThat(claim(id, "/settlements", "bina.billing", Map.of("paid", "4000", "paidOn", "2027-10-04",
            "deductions", List.of(Map.of("reason", "TDS", "amount", "400")))).raw()).contains("settle-too-much");
        c = ok(claim(id, "/settlements", "bina.billing", Map.of("paid", "3500", "paidOn", "2027-10-04", "utr", "UTR" + run,
            "deductions", List.of(Map.of("reason", "TDS", "amount", "100"), Map.of("reason", "NON_PAYABLE_ITEMS", "amount", "400", "note", "Gloves, diet"))))).body();
        assertThat(c.get("status").asString()).isEqualTo("PARTLY_SETTLED");
        assertThat(c.get("settled").asString()).isEqualTo("3500.00");
        assertThat(c.get("tds").asString()).isEqualTo("100.00");
        assertThat(c.get("deducted").asString()).isEqualTo("400.00");
        assertThat(c.get("outstanding").asString()).isEqualTo("600.00");
        // the rest: part to the patient, part written off (asked by one, approved by another)
        var acct = ok(send("GET", "/api/patients/" + s.patient() + "/account", "bina.billing", null)).body();
        String dueBefore = acct.get("due").asString();
        c = ok(claim(id, "/to-patient", "bina.billing", Map.of("amount", "300", "note", "Non-payable items, patient informed"))).body();
        acct = ok(send("GET", "/api/patients/" + s.patient() + "/account", "bina.billing", null)).body();
        assertThat(new java.math.BigDecimal(acct.get("due").asString()).subtract(new java.math.BigDecimal(dueBefore))).isEqualByComparingTo("300");
        assertThat(claim(id, "/to-patient", "bina.billing", Map.of("amount", "400", "note", "Too much")).raw()).contains("shortfall-too-much");
        c = ok(claim(id, "/write-off", "bina.billing", Map.of("amount", "300", "note", "Goodwill for a long-standing patient"))).body();
        assertThat(c.get("writeOffWaiting").asBoolean()).isTrue();
        String ask = null;
        for (var e : c.get("events")) if (e.get("kind").asString().equals("WRITE_OFF_ASKED")) ask = id(e);
        assertThat(claim(id, "/to-patient", "bina.billing", Map.of("amount", "100", "note", "While waiting")).raw()).contains("write-off-waiting");
        assertThat(claim(id, "/write-off/" + ask + "/decide", "bina.billing", Map.of("approve", true)).status()).isEqualTo(403);
        c = ok(claim(id, "/write-off/" + ask + "/decide", "omkar.owner", Map.of("approve", true, "note", "Agreed"))).body();
        assertThat(c.get("status").asString()).isEqualTo("CLOSED");
        assertThat(c.get("outstanding").asString()).isEqualTo("0.00");
        assertThat(c.get("writtenOff").asString()).isEqualTo("300.00");
        assertThat(c.get("movedToPatient").asString()).isEqualTo("300.00");
        assertThat(claim(id, "/to-patient", "bina.billing", Map.of("amount", "1", "note", "Closed")).raw()).contains("claim-closed");

        // claim papers: kept once per upload, PDF, JPEG or PNG only; opening is audited
        byte[] pdf = "%PDF-1.4 discharge summary".getBytes(StandardCharsets.US_ASCII);
        c = upload(id, "up-" + run + "-1", "Discharge summary", pdf, "summary.pdf");
        c = upload(id, "up-" + run + "-1", "Discharge summary", pdf, "summary.pdf");
        assertThat(c.get("documents")).hasSize(1);
        assertThat(uploadRaw(id, "up-" + run + "-2", "Notes", "plain text".getBytes(StandardCharsets.US_ASCII), "notes.txt")).contains("file-type");
        var file = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/claims/" + id + "/documents/" + id(c.get("documents").get(0))))
            .header("Authorization", "Bearer bina.billing").header("X-Facility-Id", A).build(), HttpResponse.BodyHandlers.ofByteArray());
        assertThat(file.body()).isEqualTo(pdf);

        // everything is insert-only
        assertThat(catchThrowable(() -> app.sql("UPDATE claim_event SET amount_paise = 0").update())).isNotNull();
        assertThat(catchThrowable(() -> app.sql("DELETE FROM claim_deduction").update())).isNotNull();
        assertThat(catchThrowable(() -> app.sql("UPDATE claim SET claimed_paise = 1").update())).isNotNull();
    }

    @Test void aRejectionKeepsItsReasonAndTheReportCountsReasonsByPayer() throws Exception {
        String mjp = payer("MJPJAY");
        String bill = finalBill(admit("Sakhu Pawar"), mjp, "4500", 10);
        String id = id(ok(send("POST", "/api/claims", "bina.billing", Map.of("billId", bill))).body());
        ok(claim(id, "/submit", "bina.billing", Map.of("claimNumber", "MJ-" + run, "submittedOn", "2027-10-12")));
        assertThat(claim(id, "/to-patient", "bina.billing", Map.of("amount", "100", "note", "Too early")).raw()).contains("claim-wrong-step");
        var c = ok(claim(id, "/reject", "bina.billing", Map.of("reason", "WAITING_PERIOD", "text", "Within the 30-day waiting period", "rejectedOn", "2027-10-12"))).body();
        assertThat(c.get("status").asString()).isEqualTo("REJECTED");
        var rep = ok(send("GET", "/api/claims/rejections?from=2027-10-01&to=2027-10-31", "bina.billing", null)).body();
        boolean found = false;
        for (var r : rep) if (r.get("payerName").asString().equals("MJPJAY " + run)) {
            assertThat(r.get("reason").asString()).isEqualTo("WAITING_PERIOD");
            assertThat(r.get("count").asInt()).isEqualTo(1);
            assertThat(r.get("amount").asString()).isEqualTo("4500.00");
            found = true;
        }
        assertThat(found).isTrue();
        c = ok(claim(id, "/appeal", "bina.billing", Map.of("note", "Policy renewed without a break; letter attached", "sentOn", "2027-10-12"))).body();
        assertThat(c.get("status").asString()).isEqualTo("SUBMITTED");
        ok(claim(id, "/reject", "bina.billing", Map.of("reason", "PRE_EXISTING", "text", "Diabetes not disclosed", "rejectedOn", "2027-10-12")));
        // the owner asks for a write-off and cannot approve it alone
        c = ok(claim(id, "/write-off", "omkar.owner", Map.of("amount", "4500", "note", "Scheme will not pay"))).body();
        String ask = null;
        for (var e : c.get("events")) if (e.get("kind").asString().equals("WRITE_OFF_ASKED")) ask = id(e);
        assertThat(claim(id, "/write-off/" + ask + "/decide", "omkar.owner", Map.of("approve", true)).raw()).contains("same-person");
        assertThat(claim(id, "/write-off/" + ask + "/decide", "zara.owner", Map.of("approve", false)).status()).isIn(403, 422);
        rep = ok(send("GET", "/api/claims/rejections?from=2027-10-01&to=2027-10-31", "bina.billing", null)).body();
        int rows = 0;
        for (var r : rep) if (r.get("payerName").asString().equals("MJPJAY " + run)) rows++;
        assertThat(rows).isEqualTo(2);
    }

    /** DEV-074 done-when: the receivables report's totals match what the claims' events say (handbook 9ay). */
    @Test void receivablesByPayerAndAgeMatchTheClaimEvents() throws Exception {
        String star = payer("Care Health");
        String sent = id(ok(send("POST", "/api/claims", "bina.billing", Map.of("billId", finalBill(admit("Ganga Wankhede"), star, "4000", 1)))).body());
        ok(claim(sent, "/submit", "bina.billing", Map.of("claimNumber", "CH-" + run, "submittedOn", "2027-10-03")));
        String notSent = id(ok(send("POST", "/api/claims", "bina.billing", Map.of("billId", finalBill(admit("Ramesh Thakre"), star, "4500", 10)))).body());
        clock.setIst(LocalDateTime.of(2027, 12, 20, 10, 0));
        ok(claim(sent, "/settlements", "bina.billing", Map.of("paid", "900", "paidOn", "2027-12-20",
            "deductions", List.of(Map.of("reason", "TDS", "amount", "100"), Map.of("reason", "COPAY", "amount", "200")))));

        assertThat(send("GET", "/api/claims/receivables", "nina.nurse", null).status()).isEqualTo(403);
        assertThat(send("GET", "/api/claims/receivables?asOf=2027-12-21", "bina.billing", null).raw()).contains("date-in-future");
        // the day before the money came: all ₹4,000 is 77 days old, the unsent claim its own column
        var before = ok(send("GET", "/api/claims/receivables?asOf=2027-12-19", "bina.billing", null)).body();
        var row = payerRow(before, "Care Health " + run);
        assertThat(row.get("claims").asInt()).isEqualTo(2);
        assertThat(row.get("notSent").asString()).isEqualTo("4500.00");
        assertThat(row.get("d61to90").asString()).isEqualTo("4000.00");
        assertThat(row.get("total").asString()).isEqualTo("8500.00");
        // today: ₹900 paid and ₹100 TDS taken off; the ₹200 co-pay deduction is still owed until moved or written off
        var now = ok(send("GET", "/api/claims/receivables", "bina.billing", null)).body();
        assertThat(now.get("asOf").asString()).isEqualTo("2027-12-20");
        row = payerRow(now, "Care Health " + run);
        assertThat(row.get("d61to90").asString()).isEqualTo("3000.00");
        assertThat(row.get("total").asString()).isEqualTo("7500.00");
        JsonNode mine = null;
        for (var c : now.get("claims")) if (c.get("claimId").asString().equals(sent)) mine = c;
        assertThat(mine.get("ageDays").asInt()).isEqualTo(78);
        assertThat(mine.get("bucket").asString()).isEqualTo("D61_90");
        assertThat(mine.get("claimNumber").asString()).isEqualTo("CH-" + run);
        for (var c : now.get("claims")) if (c.get("claimId").asString().equals(notSent)) assertThat(c.get("bucket").asString()).isEqualTo("NOT_SENT");

        // the whole branch: the report's total and claim count equal the events summed in SQL, independently of ClaimState
        for (String asOf : List.of("2027-12-19", "2027-12-20")) {
            var r = ok(send("GET", "/api/claims/receivables?asOf=" + asOf, "bina.billing", null)).body();
            long[] fromEvents = outstandingFromEvents(java.time.LocalDate.parse(asOf));
            assertThat(paise(r.get("total").get("total").asString())).as(asOf).isEqualTo(fromEvents[1]);
            assertThat(r.get("total").get("claims").asLong()).as(asOf).isEqualTo(fromEvents[0]);
            long rows = 0, listed = 0;
            for (var p : r.get("payers")) rows += paise(p.get("total").asString());
            for (var c : r.get("claims")) listed += paise(c.get("outstanding").asString());
            assertThat(rows).isEqualTo(fromEvents[1]);
            assertThat(listed).isEqualTo(fromEvents[1]);
        }
    }

    static long paise(String rupees) { return new java.math.BigDecimal(rupees).movePointRight(2).longValueExact(); }

    JsonNode payerRow(JsonNode report, String name) {
        for (var p : report.get("payers")) if (p.get("payerName").asString().equals(name)) return p;
        throw new AssertionError("no row for " + name);
    }

    /** [claims with money to come, paise to come] at branch A as of a date, straight from the event tables. */
    long[] outstandingFromEvents(java.time.LocalDate asOf) {
        reminders();   // opens the hospital-A connection
        return msgs.sql("""
                WITH ev AS (SELECT * FROM claim_event WHERE occurred_on <= ?),
                     c AS (SELECT c.id,
                                  coalesce((SELECT amount_paise FROM ev WHERE ev.claim_id = c.id AND kind = 'ENHANCED' ORDER BY seq DESC LIMIT 1), c.claimed_paise)
                                - coalesce((SELECT sum(amount_paise) FROM ev WHERE ev.claim_id = c.id AND kind IN ('SETTLED', 'TO_PATIENT')), 0)
                                - coalesce((SELECT sum(d.amount_paise) FROM claim_deduction d JOIN ev ON ev.id = d.event_id WHERE ev.claim_id = c.id AND d.reason = 'TDS'), 0)
                                - coalesce((SELECT sum(a.amount_paise) FROM ev a JOIN ev ok ON ok.answers = a.id AND ok.kind = 'WRITE_OFF_APPROVED'
                                             WHERE a.claim_id = c.id AND a.kind = 'WRITE_OFF_ASKED'), 0) AS left_paise
                             FROM claim c WHERE c.facility_id = ? AND c.created_at < ?)
                SELECT count(*), coalesce(sum(left_paise), 0) FROM c WHERE left_paise > 0""")
            .params(asOf, TestData.FACILITY_A, java.sql.Timestamp.from(asOf.plusDays(1).atStartOfDay(java.time.ZoneId.of("Asia/Kolkata")).toInstant()))
            .query((rs, n) -> new long[] {rs.getLong(1), rs.getLong(2)}).single();
    }

    JsonNode upload(String id, String uploadId, String name, byte[] bytes, String fileName) throws Exception {
        String raw = uploadRaw(id, uploadId, name, bytes, fileName);
        return json.readTree(raw);
    }
    String uploadRaw(String id, String uploadId, String name, byte[] bytes, String fileName) throws Exception {
        String b = "----amracare" + UUID.randomUUID();
        var out = new java.io.ByteArrayOutputStream();
        out.write(("--" + b + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" + fileName + "\"\r\nContent-Type: application/octet-stream\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(bytes);
        out.write(("\r\n--" + b + "--\r\n").getBytes(StandardCharsets.UTF_8));
        var r = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/claims/" + id + "/documents?uploadId=" + uploadId + "&name="
                + java.net.URLEncoder.encode(name, StandardCharsets.UTF_8)))
            .header("Content-Type", "multipart/form-data; boundary=" + b).header("Authorization", "Bearer bina.billing").header("X-Facility-Id", A)
            .POST(HttpRequest.BodyPublishers.ofByteArray(out.toByteArray())).build(), HttpResponse.BodyHandlers.ofString());
        return r.body();
    }
}
