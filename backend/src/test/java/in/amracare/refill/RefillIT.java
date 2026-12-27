package in.amracare.refill;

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

/** DEV-091 done-when: request → doctor approval → pharmacy → "ready" works (handbook 9bh). */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class RefillIT extends DatabaseIT {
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
    final String digits = String.format("98073%05d", new Random().nextInt(100000));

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

    long messages(String patient, String template) {
        return app.sql("SELECT count(*) FROM notification_message WHERE patient_id = ?::uuid AND template_code = ?").params(patient, template).query(Long.class).single();
    }
    List<String> steps(JsonNode r) { return r.get("steps").findValuesAsString("state"); }

    @Test void theRefillGoesFromThePatientToTheDoctorToThePharmacyAndIsReady() throws Exception {
        String me = "p" + digits + ".patient", stranger = "p9807399999.patient";
        String p = id(ok(send("POST", "/api/patients", "rita.reception", Map.of("fullName", "Shalini Thakre", "sex", "FEMALE", "ageYears", 58,
            "phone", digits, "confirmedNew", true))).body());
        String enc = visit(p);
        String amlo = drug("Amlodipine 5 mg tablet");
        ok(send("POST", "/api/encounters/" + enc + "/prescription", "dev.doctor", Map.of("items",
            List.of(Map.of("drugId", amlo, "dose", 1, "frequency", "OD", "durationDays", 30, "timing", "AFTER_FOOD")), "sign", true, "baseVersion", 0)));
        String rx = id(ok(send("GET", "/api/patient/records/" + p + "/visits/" + enc, me, null)).body().get("prescription"));
        String path = "/api/patient/records/" + p + "/prescriptions/" + rx + "/refills";

        // the patient asks; once only; another number cannot
        assertThat(send("POST", path, stranger, null).raw()).contains("patient-not-found");
        var r = ok(send("POST", path, me, Map.of("note", "Tablets finish on Friday"))).body();
        assertThat(r.get("state").asString()).isEqualTo("REQUESTED");
        assertThat(r.get("medicines").get(0).asString()).contains("Amlodipine");
        assertThat(send("POST", path, me, null).raw()).contains("refill-open");

        // the doctor sees it and approves; the pharmacist may not
        assertThat(send("GET", "/api/refills?state=REQUESTED", "pat.pharmacist", null).status()).isEqualTo(403);
        var waiting = ok(send("GET", "/api/refills?state=REQUESTED", "dev.doctor", null)).body();
        assertThat(waiting.findValuesAsString("id")).contains(id(r));
        assertThat(send("POST", "/api/refills/" + id(r) + "/approve", "pat.pharmacist", Map.of()).status()).isEqualTo(403);
        assertThat(send("POST", "/api/refills/" + id(r) + "/ready", "pat.pharmacist", null).raw()).contains("refill-state");   // not approved yet
        var approved = ok(send("POST", "/api/refills/" + id(r) + "/approve", "dev.doctor", Map.of("note", "Continue the same"))).body();
        assertThat(approved.get("state").asString()).isEqualTo("APPROVED");
        assertThat(messages(p, "refill.approved")).isEqualTo(1);
        assertThat(send("POST", "/api/refills/" + id(r) + "/approve", "dev.doctor", Map.of()).raw()).contains("refill-state");
        assertThat(send("POST", "/api/patient/records/" + p + "/refills/" + id(r) + "/cancel", me, null).raw()).contains("refill-state");

        // the pharmacy prepares it: ready, the patient is told; then collected
        assertThat(ok(send("GET", "/api/refills?state=APPROVED", "pat.pharmacist", null)).body().findValuesAsString("id")).contains(id(r));
        ok(send("POST", "/api/refills/" + id(r) + "/ready", "pat.pharmacist", null));
        assertThat(messages(p, "refill.ready")).isEqualTo(1);
        var tracker = ok(send("GET", "/api/patient/records/" + p + "/refills", me, null)).body().get(0);
        assertThat(tracker.get("state").asString()).isEqualTo("READY");
        assertThat(steps(tracker)).containsExactly("REQUESTED", "APPROVED", "READY");
        ok(send("POST", "/api/refills/" + id(r) + "/collected", "pat.pharmacist", null));
        assertThat(steps(ok(send("GET", "/api/patient/records/" + p + "/refills", me, null)).body().get(0))).containsExactly("REQUESTED", "APPROVED", "READY", "COLLECTED");

        // the next one is declined with a reason the patient is told
        var r2 = ok(send("POST", path, me, null)).body();
        assertThat(send("POST", "/api/refills/" + id(r2) + "/decline", "dev.doctor", Map.of("reason", "")).status()).isEqualTo(400);
        var declined = ok(send("POST", "/api/refills/" + id(r2) + "/decline", "dev.doctor", Map.of("reason", "BP needs checking first"))).body();
        assertThat(declined.get("state").asString()).isEqualTo("DECLINED");
        assertThat(app.sql("SELECT params::text FROM notification_message WHERE patient_id = ?::uuid AND template_code = 'refill.declined'").param(p).query(String.class).single())
            .contains("BP needs checking first");

        // the patient cancels one while it waits; the doctor can no longer approve it
        var r3 = ok(send("POST", path, me, null)).body();
        assertThat(ok(send("POST", "/api/patient/records/" + p + "/refills/" + id(r3) + "/cancel", me, null)).body().get("state").asString()).isEqualTo("CANCELLED");
        assertThat(send("POST", "/api/refills/" + id(r3) + "/approve", "dev.doctor", Map.of()).raw()).contains("refill-state");

        // a prescription changed after the request cannot be approved as asked
        var r4 = ok(send("POST", path, me, null)).body();
        ok(send("POST", "/api/encounters/" + enc + "/prescription", "dev.doctor", Map.of("items",
            List.of(Map.of("drugId", amlo, "dose", 2, "frequency", "OD", "durationDays", 30, "timing", "AFTER_FOOD")), "sign", true, "baseVersion", 1,
            "reason", "Dose raised")));
        assertThat(send("POST", "/api/refills/" + id(r4) + "/approve", "dev.doctor", Map.of()).raw()).contains("rx-changed");
        ok(send("POST", "/api/refills/" + id(r4) + "/decline", "dev.doctor", Map.of("reason", "Dose changed: ask again")));

        // six months on, the patient must see the doctor
        clock.setIst(LocalDateTime.ofInstant(clock.instant(), ZoneId.of("Asia/Kolkata")).plusDays(181));
        assertThat(send("POST", path, me, null).raw()).contains("rx-too-old");
    }
}
