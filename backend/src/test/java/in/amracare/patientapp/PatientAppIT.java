package in.amracare.patientapp;

import in.amracare.billing.FakePaymentGateway;
import in.amracare.documents.Documents;
import in.amracare.documents.RenderedDocument;
import in.amracare.documents.RxSheet;
import in.amracare.numbering.NumberSeries;
import in.amracare.shared.Lang;
import in.amracare.shared.UserError;
import in.amracare.support.DatabaseIT;
import in.amracare.support.TestClock;
import in.amracare.support.TestData;
import in.amracare.support.TestTokens;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/** DEV-090 (handbook 9bg): the patient app reads its own record only: visits with what the doctor signed, the
 *  prescription in force and its PDF, lab reports once the doctor has seen them, bills, and pays a bill by UPI. */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class PatientAppIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired TestClock.Settable clock;
    @Autowired NumberSeries numbers;
    @MockitoBean Documents documents;
    final HttpClient http = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    static final String A = TestData.FACILITY_A.toString();
    static final byte[] FAKE = "%PDF-1.7 stand-in".getBytes(StandardCharsets.US_ASCII);
    static final byte[] PDF = "%PDF-1.4\n1 0 obj<<>>endobj\n%%EOF".getBytes(StandardCharsets.US_ASCII);
    static JdbcClient app;
    final String digits = String.format("98072%05d", new Random().nextInt(100000));

    @BeforeEach void setUp() throws Exception {
        TestData.ensureSeeded();
        for (var s : Map.of("mrn", "TA1", "mrn-temp", "TT1").entrySet()) {
            try { numbers.configure(TestData.TENANT_A, TestData.FACILITY_A, s.getKey(), s.getValue()); }
            catch (UserError e) { if (!e.code().equals("series-exists")) throw e; }
        }
        clock.setIst(LocalDate.now(ZoneId.of("Asia/Kolkata")).plusWeeks(13).with(DayOfWeek.TUESDAY).atTime(10, 5));
        if (app == null) app = JdbcClient.create(new SingleConnectionDataSource(DatabaseIT.jdbcUrl(), "amracare_app", "amracare", true));
        app.sql("SELECT set_config('app.tenant_id', ?, false)").param(TestData.TENANT_A.toString()).query(String.class).single();
        ok(send("POST", "/api/drugs/starter", "ajay.admin", null));
        ok(send("POST", "/api/lab-tests/starter", "ajay.admin", null));
        when(documents.prescription(any(RxSheet.class), any(Lang.class))).thenAnswer(i ->
            new RenderedDocument(FAKE, "prescription", 2, ((Lang) i.getArgument(1)).code(), "a".repeat(64)));
    }
    @AfterEach void tearDown() { clock.reset(); }

    record Res(int status, JsonNode body, String raw, byte[] bytes, String type) {}
    Res send(String method, String path, String token, Object body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "application/json").header("X-Facility-Id", A);
        if (token != null) b.header("Authorization", "Bearer " + token);
        if (!method.equals("GET")) b.header("Idempotency-Key", "k-" + UUID.randomUUID());
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        return answer(http.send(b.build(), HttpResponse.BodyHandlers.ofByteArray()));
    }
    Res answer(HttpResponse<byte[]> r) throws Exception {
        String raw = new String(r.body(), StandardCharsets.UTF_8);
        String type = r.headers().firstValue("Content-Type").orElse("");
        return new Res(r.statusCode(), type.contains("json") && !raw.isBlank() ? json.readTree(raw) : null, raw, r.body(), type);
    }
    Res ok(Res r) { assertThat(r.status()).as(r.raw()).isBetween(200, 201); return r; }
    Res upload(String itemId, byte[] file, Map<String, String> fields) throws Exception {
        String boundary = "----amracare" + UUID.randomUUID();
        var out = new ByteArrayOutputStream();
        for (var f : fields.entrySet())
            out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + f.getKey() + "\"\r\n\r\n" + f.getValue() + "\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"cbc.pdf\"\r\nContent-Type: application/octet-stream\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(file);
        out.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/lab-items/" + itemId + "/result"))
            .header("Content-Type", "multipart/form-data; boundary=" + boundary).header("X-Facility-Id", A).header("Authorization", "Bearer rita.reception")
            .POST(HttpRequest.BodyPublishers.ofByteArray(out.toByteArray()));
        return answer(http.send(b.build(), HttpResponse.BodyHandlers.ofByteArray()));
    }
    LocalDate day() { return LocalDate.ofInstant(clock.instant(), ZoneId.of("Asia/Kolkata")); }
    static String id(JsonNode n) { return n.get("id").asString(); }
    /** Cashfree's webhook signature, as the pretend gateway checks it. */
    static String sign(String data) throws Exception {
        var mac = javax.crypto.Mac.getInstance("HmacSHA256");
        mac.init(new javax.crypto.spec.SecretKeySpec(FakePaymentGateway.SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return Base64.getEncoder().encodeToString(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
    }

    String visit(String patient) throws Exception {
        var d = ok(send("POST", "/api/doctors", "ajay.admin", Map.of("fullName", "Dr. App " + UUID.randomUUID().toString().substring(0, 6), "specialty", "Medicine")));
        var r = ok(send("POST", "/api/schedule-rules", "ajay.admin", Map.of("doctorId", id(d.body()), "facilityId", A,
            "weekday", day().getDayOfWeek().getValue(), "start", "10:00", "end", "13:00", "slotMinutes", 10, "validFrom", day().toString())));
        String t = id(ok(send("POST", "/api/queue/tokens", "rita.reception", Map.of("sessionKey", "R:" + id(r.body()) + ":" + day(), "patientId", patient))).body());
        return id(ok(send("POST", "/api/encounters", "dev.doctor", Map.of("tokenId", t))).body());
    }
    String drug(String label) throws Exception {
        var found = ok(send("GET", "/api/drugs?limit=50&q=" + URLEncoder.encode(label.split(" ")[0], StandardCharsets.UTF_8), "dev.doctor", null)).body();
        for (var d : found) if (d.get("label").asString().equals(label)) return id(d);
        throw new AssertionError(label);
    }
    String test(String code) throws Exception {
        for (var t : ok(send("GET", "/api/lab-tests?limit=100&q=" + URLEncoder.encode(code, StandardCharsets.UTF_8), "dev.doctor", null)).body())
            if (t.get("code").asString().equals(code)) return id(t);
        throw new AssertionError(code);
    }

    @Test void thePatientSeesTheirSignedRecordAndPaysTheBillByUpi() throws Exception {
        String me = "p" + digits + ".patient", stranger = "p9807299999.patient";
        String p = id(ok(send("POST", "/api/patients", "rita.reception", Map.of("fullName", "Kavita Bobade", "sex", "FEMALE", "ageYears", 41,
            "phone", digits, "confirmedNew", true))).body());
        String enc = visit(p);
        ok(send("POST", "/api/vitals", "nina.nurse", Map.of("patientId", p, "systolic", 150, "diastolic", 95, "pulse", 88)));
        ok(send("POST", "/api/encounters/" + enc + "/note", "dev.doctor", Map.of("text", Map.of("chiefComplaint", "Headache for a week",
            "examination", "Fundus normal; private exam note", "diagnosis", "Hypertension, stage 2", "plan", "Low salt diet; walk 30 minutes a day", "followUp", "2 weeks"),
            "sign", true, "baseVersion", 0)));
        ok(send("POST", "/api/encounters/" + enc + "/prescription", "dev.doctor", Map.of("items",
            List.of(Map.of("drugId", drug("Amlodipine 5 mg tablet"), "dose", 1, "frequency", "OD", "durationDays", 30, "timing", "AFTER_FOOD")), "sign", true, "baseVersion", 0)));
        var order = ok(send("POST", "/api/encounters/" + enc + "/lab-orders", "dev.doctor", Map.of("testIds", List.of(test("CBC"))))).body();
        String item = id(order.get("items").get(0));

        // visits: only this record's, with what the doctor signed for the patient
        assertThat(send("GET", "/api/patient/records/" + p + "/visits", "rita.reception", null).status()).isIn(401, 403);
        assertThat(send("GET", "/api/patient/records/" + p + "/visits", stranger, null).raw()).contains("patient-not-found");
        var visits = ok(send("GET", "/api/patient/records/" + p + "/visits", me, null)).body();
        assertThat(visits.size()).isEqualTo(1);
        assertThat(visits.get(0).get("diagnosis").asString()).isEqualTo("Hypertension, stage 2");
        assertThat(visits.get(0).get("prescription").asBoolean()).isTrue();
        var v = ok(send("GET", "/api/patient/records/" + p + "/visits/" + enc, me, null));
        assertThat(v.raw()).doesNotContain("private exam note");   // the examination and history stay with the doctors
        assertThat(v.body().get("note").get("advice").asString()).isEqualTo("Low salt diet; walk 30 minutes a day");
        assertThat(v.body().get("prescription").get("medicines").get(0).get("name").asString()).contains("Amlodipine");
        assertThat(v.body().get("vitals").get(0).get("systolic").asInt()).isEqualTo(150);
        assertThat(v.body().get("tests").get(0).get("state").asString()).isEqualTo("WAITING");

        // the prescription PDF, once made (the PDF is made just after signing)
        String rx = id(v.body().get("prescription"));
        Res pdf = null;
        for (int i = 0; i < 50; i++) { pdf = send("GET", "/api/patient/records/" + p + "/prescriptions/" + rx + "/pdf", me, null); if (pdf.status() == 200) break; Thread.sleep(100); }
        assertThat(pdf.status()).as(pdf.raw()).isEqualTo(200);
        assertThat(pdf.type()).contains("application/pdf");
        assertThat(pdf.bytes()).isEqualTo(FAKE);
        assertThat(send("GET", "/api/patient/records/" + p + "/prescriptions/" + rx + "/pdf", stranger, null).status()).isEqualTo(422);

        // a lab report: in, but the doctor has not seen it, so the patient waits
        var up = ok(upload(item, PDF, Map.of("uploadId", "up-" + digits.substring(2), "summary", "Haemoglobin 10.2 (low)", "abnormal", "true"))).body();
        String result = id(up.get("result"));
        var t1 = ok(send("GET", "/api/patient/records/" + p + "/visits/" + enc, me, null)).body().get("tests").get(0);
        assertThat(t1.get("state").asString()).isEqualTo("WITH_DOCTOR");
        assertThat(t1.get("summary").isNull()).isTrue();
        assertThat(send("GET", "/api/patient/records/" + p + "/lab-results/" + result + "/file", me, null).raw()).contains("report-not-ready");
        ok(send("POST", "/api/lab-results/" + result + "/review", "dev.doctor", Map.of("comment", "Start iron; repeat in a month")));
        var t2 = ok(send("GET", "/api/patient/records/" + p + "/visits/" + enc, me, null)).body().get("tests").get(0);
        assertThat(t2.get("state").asString()).isEqualTo("READY");
        assertThat(t2.get("doctorComment").asString()).isEqualTo("Start iron; repeat in a month");
        assertThat(ok(send("GET", "/api/patient/records/" + p + "/lab-results/" + result + "/file", me, null)).bytes()).isEqualTo(PDF);

        // a bill of ₹300, ₹100 paid at the desk; the app pays the ₹200 left by UPI
        ok(send("POST", "/api/charge-items/starter", "ajay.admin", null));
        String consult = null;
        for (var x : ok(send("GET", "/api/charge-items", "bina.billing", null)).body()) if (x.get("code").asString().equals("OPD-CONSULT")) consult = id(x);
        var b = ok(send("POST", "/api/bills", "bina.billing", Map.of("patientId", p))).body();
        assertThat(ok(send("GET", "/api/patient/records/" + p + "/bills", me, null)).body().size()).as("no drafts").isZero();
        b = ok(send("POST", "/api/bills/" + id(b) + "/charges", "bina.billing", Map.of("chargeItemId", consult, "qty", 1, "version", b.get("version").asInt()))).body();
        b = ok(send("POST", "/api/bills/" + id(b) + "/finalise", "bina.billing", Map.of("version", b.get("version").asInt()))).body();
        ok(send("POST", "/api/bills/" + id(b) + "/payments/cash", "rita.reception", Map.of("amount", "100")));
        var bills = ok(send("GET", "/api/patient/records/" + p + "/bills", me, null)).body();
        assertThat(bills.get(0).get("payable").asString()).isEqualTo("300.00");
        assertThat(bills.get(0).get("due").asString()).isEqualTo("200.00");
        assertThat(send("POST", "/api/patient/records/" + p + "/bills/" + id(b) + "/upi", stranger, null).raw()).contains("patient-not-found");
        var upi = ok(send("POST", "/api/patient/records/" + p + "/bills/" + id(b) + "/upi", me, null)).body();
        assertThat(upi.get("amount").asString()).isEqualTo("200.00");
        assertThat(upi.get("upiLink").asString()).startsWith("upi://");
        assertThat(send("POST", "/api/patient/records/" + p + "/bills/" + id(b) + "/upi", me, null).raw()).contains("upi-pending");
        assertThat(ok(send("GET", "/api/patient/records/" + p + "/bills/" + id(b), me, null)).body().get("bill").get("upiWaiting").asBoolean()).isTrue();
        assertThat(app.sql("SELECT created_by FROM payment WHERE id = ?::uuid").param(upi.get("paymentId").asString()).query(String.class).single()).isEqualTo("patient:p" + digits);

        // the bank confirms (the gateway's webhook): the bill is paid
        String orderId = app.sql("SELECT gateway_order_id FROM payment WHERE id = ?::uuid").param(upi.get("paymentId").asString()).query(String.class).single();
        String body = json.writeValueAsString(Map.of("type", "PAYMENT_SUCCESS_WEBHOOK", "event_time", "2027-03-10T11:05:00+05:30", "data", Map.of(
            "order", Map.of("order_id", orderId, "order_amount", "200.00", "order_currency", "INR"),
            "payment", Map.of("cf_payment_id", "cf-" + digits, "payment_status", "SUCCESS", "payment_amount", "200.00", "payment_group", "upi"))));
        String ts = "1773120900";
        var hook = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/webhooks/payments")).header("Content-Type", "application/json")
            .header("x-webhook-timestamp", ts).header("x-webhook-signature", sign(ts + body))
            .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(hook.statusCode()).as(hook.body()).isBetween(200, 204);
        var paid = ok(send("GET", "/api/patient/records/" + p + "/bills/" + id(b), me, null)).body();
        assertThat(paid.get("bill").get("due").asString()).isEqualTo("0.00");
        assertThat(paid.get("bill").get("upiWaiting").asBoolean()).isFalse();
        assertThat(paid.get("payments").findValuesAsString("method")).containsExactly("CASH", "UPI");
        assertThat(paid.get("lines").get(0).get("amount").asString()).isEqualTo("300.00");
        assertThat(send("POST", "/api/patient/records/" + p + "/bills/" + id(b) + "/upi", me, null).raw()).contains("fully paid");
    }

    @Test void aPatientAsksForTheirLoginToBeDeletedAndOperationsDoIt() throws Exception {
        String me = "p" + digits + ".patient";
        var asked = ok(send("POST", "/api/patient/account/deletion", me, Map.of("reason", "I changed my number"))).body();
        var again = ok(send("POST", "/api/patient/account/deletion", me, null)).body();
        assertThat(again.get("requestedAt").asString()).as("asking twice keeps one request").isEqualTo(asked.get("requestedAt").asString());
        assertThat(send("GET", "/api/platform/login-deletions", "ajay.admin", null).status()).isEqualTo(403);
        var rows = ok(send("GET", "/api/platform/login-deletions", "olga.platform-ops", null)).body();
        JsonNode mine = null;
        for (var r : rows) if (r.get("phone").asString().equals("+91" + digits)) mine = r;
        assertThat(mine).isNotNull();
        assertThat(mine.get("reason").asString()).isEqualTo("I changed my number");
        assertThat(mine.get("doneAt").isNull()).isTrue();
        var done = ok(send("POST", "/api/platform/login-deletions/" + id(mine) + "/done", "olga.platform-ops", Map.of("note", "Keycloak user deleted"))).body();
        assertThat(done.get("doneName").asString()).isNotBlank();
        assertThat(send("POST", "/api/platform/login-deletions/" + id(mine) + "/done", "olga.platform-ops", Map.of()).raw()).contains("deletion-done");
        assertThat(app.sql("SELECT count(*) FROM patient_login_deletion WHERE phone = ? AND done_at IS NULL").param("+91" + digits).query(Long.class).single()).isZero();
    }
}
