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

/** DEV-060 done-when: the final bill's payer and patient split matches the approved pre-authorisation (handbook 9at). */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class FinalBillsIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired TestClock.Settable clock;
    @Autowired BedChargeJob job;
    @Autowired in.amracare.numbering.NumberSeries numbers;
    @MockitoSpyBean Documents documents;   // the PDF step only (Gotenberg is not here)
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

    @Test void theSplitMatchesTheApprovedPreauthorisation() throws Exception {
        assertThat(send("POST", "/api/payers", "rita.reception", Map.of("name", "Nope " + run, "kind", "TPA")).status()).isEqualTo(403);
        String star = payer("Star Health");
        assertThat(send("POST", "/api/payers", "bina.billing", Map.of("name", "star health " + run, "kind", "INSURER")).raw()).contains("payer-exists");

        Stay s = admit("Lata Raut");
        ok(send("POST", "/api/patients/" + s.patient() + "/advances/cash", "bina.billing", Map.of("amount", "5000")));
        // the pre-authorisation: ₹3,000 approved, then an enhancement to ₹4,000 (insert-only; the latest counts)
        var pa = ok(send("POST", "/api/admissions/" + s.admission() + "/preauth", "bina.billing", Map.of("payerId", star, "policyNumber", "P/2027/" + run))).body();
        assertThat(pa.get("approved").asString()).isEqualTo("0.00");
        assertThat(send("POST", "/api/admissions/" + s.admission() + "/preauth", "bina.billing", Map.of("payerId", star, "policyNumber", "X")).raw()).contains("preauth-exists");
        ready(s.admission(), "5000");
        ok(send("POST", "/api/admissions/" + s.admission() + "/preauth/decisions", "bina.billing", Map.of("status", "APPROVED", "approvedRupees", "3000", "reference", "AL-1")));
        ok(send("POST", "/api/admissions/" + s.admission() + "/preauth/requests", "bina.billing", Map.of("requestedRupees", "4000", "note", "Enhancement")));
        pa = ok(send("POST", "/api/admissions/" + s.admission() + "/preauth/decisions", "bina.billing", Map.of("status", "APPROVED", "approvedRupees", "4000", "reference", "AL-2", "note", "Enhancement"))).body();
        assertThat(pa.get("approved").asString()).isEqualTo("4000.00");
        assertThat(pa.get("decisions")).hasSize(2);

        // the final bill waits for the discharge
        assertThat(send("POST", "/api/admissions/" + s.admission() + "/final-bill", "bina.billing", null).raw()).contains("not-discharged");
        for (int d = 2; d <= 3; d++) { clock.setIst(LocalDateTime.of(2027, 10, d, 0, 5)); job.runFor(TestData.TENANT_A); }
        clock.setIst(LocalDateTime.of(2027, 10, 3, 11, 0));
        discharge(s.admission(), "2027-10-03T04:30:00Z");

        assertThat(ok(send("GET", "/api/final-bills/waiting", "bina.billing", null)).body().findValuesAsString("admissionId")).contains(s.admission());
        // three bed days as one line; a diet charge added by hand and marked as the patient's (the insurer does not pay it)
        assertThat(send("POST", "/api/admissions/" + s.admission() + "/final-bill", "nina.nurse", null).status()).isEqualTo(403);
        var f = ok(send("POST", "/api/admissions/" + s.admission() + "/final-bill", "bina.billing", null)).body();
        var bill = f.get("bill");
        assertThat(bill.get("status").asString()).isEqualTo("DRAFT");
        assertThat(bill.get("lines")).hasSize(1);
        assertThat(bill.get("lines").get(0).get("description").asString()).isEqualTo("Bed charges · Fin " + run + n + " (per day)");
        assertThat(bill.get("lines").get(0).get("qty").asInt()).isEqualTo(3);
        assertThat(f.get("payerShare").asString()).isEqualTo("4000.00");
        assertThat(f.get("patientShare").asString()).isEqualTo("500.00");
        String diet = id(ok(send("POST", "/api/charge-items", "ajay.admin", Map.of("code", "DT" + run, "name", "Diet " + run, "kind", "OTHER", "price", "350", "taxCategory", "EXEMPT"))).body());
        bill = ok(send("POST", "/api/bills/" + id(bill) + "/charges", "bina.billing", Map.of("chargeItemId", diet, "qty", 1, "version", bill.get("version").asInt()))).body();
        String dietLine = null;
        for (var l : bill.get("lines")) if (l.get("source").asString().equals("CHARGE")) dietLine = id(l);
        f = ok(send("POST", "/api/admissions/" + s.admission() + "/final-bill/lines/" + dietLine + "/patient-only", "bina.billing",
            Map.of("patientOnly", true, "version", bill.get("version").asInt()))).body();
        // refreshing keeps the draft (the stay lines are unchanged), and the mark
        f = ok(send("POST", "/api/admissions/" + s.admission() + "/final-bill", "bina.billing", null)).body();
        assertThat(f.get("total").asString()).isEqualTo("4850.00");
        assertThat(f.get("payerShare").asString()).isEqualTo("4000.00");     // the approved amount, below the ₹4,500 it may pay
        assertThat(f.get("patientShare").asString()).isEqualTo("850.00");
        assertThat(f.get("depositHeld").asString()).isEqualTo("5000.00");
        assertThat(f.get("patientDue").asString()).isEqualTo("0.00");
        assertThat(f.get("depositLeft").asString()).isEqualTo("4150.00");
        assertThat(f.get("payer").get("approved").asString()).isEqualTo("4000.00");
        assertThat(f.get("payer").get("reference").asString()).isEqualTo("AL-2");
        int version = f.get("bill").get("version").asInt();
        String billId = id(f.get("bill"));

        // the ordinary finalise is refused; a stale split is refused
        assertThat(send("POST", "/api/bills/" + billId + "/finalise", "bina.billing", Map.of("version", version)).raw()).contains("ipd-final-bill");
        assertThat(send("POST", "/api/admissions/" + s.admission() + "/final-bill/finalise", "bina.billing", Map.of("version", version, "payerShare", "4500")).raw())
            .contains("split-changed");

        f = ok(send("POST", "/api/admissions/" + s.admission() + "/final-bill/finalise", "bina.billing", Map.of("version", version, "payerShare", "4000.00"))).body();
        bill = f.get("bill");
        assertThat(bill.get("status").asString()).isEqualTo("FINAL");
        assertThat(bill.get("number").asString()).isNotBlank();
        assertThat(bill.get("payerShare").get("amount").asString()).isEqualTo("4000.00");
        assertThat(bill.get("payerShare").get("approved").asString()).isEqualTo("4000.00");
        assertThat(bill.get("payerShare").get("patientOnly").asString()).isEqualTo("350.00");
        assertThat(bill.get("payerShare").get("patientShare").asString()).isEqualTo("850.00");
        assertThat(f.get("patientDue").asString()).isEqualTo("0.00");          // the deposit paid the patient's share
        var acct = ok(send("GET", "/api/patients/" + s.patient() + "/account", "bina.billing", null)).body();
        assertThat(acct.get("balance").asString()).isEqualTo("4150.00");    // the rest is the patient's to get back
        assertThat(acct.get("due").asString()).isEqualTo("0.00");
        String page = ok(send("GET", "/api/bills/" + billId + "/print", "bina.billing", null)).raw();
        assertThat(page).contains("Star Health " + run + " pays ₹4000.00").contains("Patient pays ₹850.00");

        assertThat(ok(send("GET", "/api/final-bills/waiting", "bina.billing", null)).body().findValuesAsString("admissionId")).doesNotContain(s.admission());
        // finalised: no later answer, no second bill, the share is insert-only
        assertThat(send("POST", "/api/admissions/" + s.admission() + "/preauth/decisions", "bina.billing", Map.of("status", "APPROVED", "approvedRupees", "4500", "reference", "AL-3")).raw())
            .contains("bill-final");
        assertThat(id(ok(send("POST", "/api/admissions/" + s.admission() + "/final-bill", "bina.billing", null)).body().get("bill"))).isEqualTo(billId);
        assertThat(catchThrowable(() -> app.sql("UPDATE bill_payer_share SET amount_paise = 0 WHERE bill_id = ?::uuid").param(billId).update())).isNotNull();
        assertThat(catchThrowable(() -> app.sql("UPDATE preauth_decision SET approved_paise = 0").update())).isNotNull();
    }

    @Test void aWaitingPreauthorisationHoldsTheBillAndARejectionLeavesItAllToThePatient() throws Exception {
        String tpa = payer("Medi Assist");
        Stay s = admit("Ganesh Wankhede");
        ok(send("POST", "/api/admissions/" + s.admission() + "/preauth", "bina.billing", Map.of("payerId", tpa, "policyNumber", "MA-" + run)));
        clock.setIst(LocalDateTime.of(2027, 10, 1, 18, 0));
        discharge(s.admission(), "2027-10-01T12:00:00Z");
        var f = ok(send("POST", "/api/admissions/" + s.admission() + "/final-bill", "bina.billing", null)).body();
        assertThat(f.get("preauthWaiting").asBoolean()).isTrue();
        assertThat(f.get("total").asString()).isEqualTo("1500.00");
        int version = f.get("bill").get("version").asInt();
        assertThat(send("POST", "/api/admissions/" + s.admission() + "/final-bill/finalise", "bina.billing", Map.of("version", version, "payerShare", "0")).raw())
            .contains("preauth-waiting");
        ready(s.admission(), "2000");
        ok(send("POST", "/api/admissions/" + s.admission() + "/preauth/decisions", "bina.billing", Map.of("status", "REJECTED", "approvedRupees", "0", "reference", "RJ-1",
            "note", "Not covered in the first 30 days")));
        f = fb(s.admission());
        assertThat(f.get("preauthRejected").asBoolean()).isTrue();
        assertThat(f.get("payerShare").asString()).isEqualTo("0.00");
        f = ok(send("POST", "/api/admissions/" + s.admission() + "/final-bill/finalise", "bina.billing", Map.of("version", version, "payerShare", "0"))).body();
        assertThat(f.get("bill").get("status").asString()).isEqualTo("FINAL");
        assertThat(f.get("bill").hasNonNull("payerShare")).isFalse();
        assertThat(f.get("patientDue").asString()).isEqualTo("1500.00");
    }
}
