package in.amracare.clinical;

import in.amracare.numbering.NumberSeries;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** DEV-033 done-when: order → result → patient record works. Real HTTP (multipart uploads) and database. */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class LabOrdersIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired TestClock.Settable clock;
    @Autowired NumberSeries numbers;
    final HttpClient http = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    static final String A = TestData.FACILITY_A.toString();
    static final byte[] PDF = "%PDF-1.4\n1 0 obj<<>>endobj\n%%EOF".getBytes(StandardCharsets.US_ASCII);
    static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 0x10, 'J', 'F', 'I', 'F'};
    static int phone = 0;
    static JdbcClient app;

    @BeforeEach void setUp() throws Exception {
        TestData.ensureSeeded();
        for (var s : Map.of("mrn", "TA1", "mrn-temp", "TT1").entrySet()) {
            try { numbers.configure(TestData.TENANT_A, TestData.FACILITY_A, s.getKey(), s.getValue()); }
            catch (UserError e) { if (!e.code().equals("series-exists")) throw e; }
        }
        clock.setIst(LocalDate.now(ZoneId.of("Asia/Kolkata")).plusWeeks(11).with(DayOfWeek.THURSDAY).atTime(10, 5));
        if (app == null) app = JdbcClient.create(new SingleConnectionDataSource(DatabaseIT.jdbcUrl(), "amracare_app", "amracare", true));
        app.sql("SELECT set_config('app.tenant_id', ?, false)").param(TestData.TENANT_A.toString()).query(String.class).single();
        var r = ok(send("POST", "/api/lab-tests/starter", "ajay.admin", null)).body();
        assertThat(r.get("added").asInt() + r.get("alreadyThere").asInt()).isGreaterThanOrEqualTo(32);
    }
    @AfterEach void tearDown() { clock.reset(); }

    record Res(int status, JsonNode body, String raw, byte[] bytes, HttpHeaders headers) {}
    Res send(String method, String path, String token, Object body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "application/json").header("X-Facility-Id", A);
        if (token != null) b.header("Authorization", "Bearer " + token);
        if (!method.equals("GET")) b.header("Idempotency-Key", "k-" + UUID.randomUUID());
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        return answer(http.send(b.build(), HttpResponse.BodyHandlers.ofByteArray()));
    }
    Res answer(HttpResponse<byte[]> r) throws Exception {
        String raw = new String(r.body(), StandardCharsets.UTF_8);
        boolean isJson = r.headers().firstValue("Content-Type").orElse("").contains("json") && !raw.isBlank();
        return new Res(r.statusCode(), isJson ? json.readTree(raw) : null, raw, r.body(), r.headers());
    }
    Res ok(Res r) { assertThat(r.status()).as(r.raw()).isBetween(200, 201); return r; }

    /** A multipart upload as the web app sends it. */
    Res upload(String itemId, String who, byte[] file, String name, Map<String, String> fields) throws Exception {
        String boundary = "----amracare" + UUID.randomUUID();
        var out = new ByteArrayOutputStream();
        for (var f : fields.entrySet())
            out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + f.getKey() + "\"\r\n\r\n" + f.getValue() + "\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" + name + "\"\r\nContent-Type: application/octet-stream\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(file);
        out.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/lab-items/" + itemId + "/result"))
            .header("Content-Type", "multipart/form-data; boundary=" + boundary).header("X-Facility-Id", A).header("Authorization", "Bearer " + who)
            .POST(HttpRequest.BodyPublishers.ofByteArray(out.toByteArray()));
        return answer(http.send(b.build(), HttpResponse.BodyHandlers.ofByteArray()));
    }

    LocalDate day() { return LocalDate.ofInstant(clock.instant(), ZoneId.of("Asia/Kolkata")); }
    String visit(String patient) throws Exception {
        var d = ok(send("POST", "/api/doctors", "ajay.admin", Map.of("fullName", "Dr. Lab " + UUID.randomUUID().toString().substring(0, 6), "specialty", "Medicine")));
        var r = ok(send("POST", "/api/schedule-rules", "ajay.admin", Map.of("doctorId", d.body().get("id").asString(), "facilityId", A,
            "weekday", day().getDayOfWeek().getValue(), "start", "10:00", "end", "13:00", "slotMinutes", 10, "validFrom", day().toString())));
        String t = ok(send("POST", "/api/queue/tokens", "rita.reception", Map.of("sessionKey", "R:" + r.body().get("id").asString() + ":" + day(),
            "patientId", patient))).body().get("id").asString();
        return ok(send("POST", "/api/encounters", "dev.doctor", Map.of("tokenId", t))).body().get("id").asString();
    }
    String patient(String name) throws Exception {
        return ok(send("POST", "/api/patients", "rita.reception", Map.of("fullName", name, "sex", "FEMALE", "ageYears", 34,
            "phone", "98050" + String.format("%05d", ++phone), "confirmedNew", true))).body().get("id").asString();
    }
    String test(String code) throws Exception {
        for (var t : ok(send("GET", "/api/lab-tests?limit=100&q=" + URLEncoder.encode(code, StandardCharsets.UTF_8), "dev.doctor", null)).body())
            if (t.get("code").asString().equals(code)) return t.get("id").asString();
        throw new AssertionError(code);
    }
    static JsonNode item(JsonNode order, String name) {
        for (var i : order.get("items")) if (i.get("testName").asString().startsWith(name)) return i;
        throw new AssertionError(name);
    }

    @Test void theDoctorOrdersTheDeskUploadsAndTheResultIsInThePatientsRecord() throws Exception {
        String p = patient("Lab Patient");
        String enc = visit(p);
        String cbc = test("CBC"), ns1 = test("DENGUE-NS1"), xray = test("XR-CHEST");
        assertThat(send("POST", "/api/encounters/" + enc + "/lab-orders", "nina.nurse", Map.of("testIds", List.of(cbc))).status()).isEqualTo(403);
        assertThat(send("POST", "/api/encounters/" + enc + "/lab-orders", "dev.doctor", Map.of("testIds", List.of(cbc, cbc))).raw()).contains("lab-test-twice");
        var order = ok(send("POST", "/api/encounters/" + enc + "/lab-orders", "dev.doctor",
            Map.of("testIds", List.of(cbc, ns1, xray), "urgency", "URGENT", "note", "Fever 4 days"))).body();
        assertThat(order.get("items").size()).isEqualTo(3);
        assertThat(order.get("orderedByName").asString()).isEqualTo("Test dev");
        assertThat(send("POST", "/api/encounters/" + enc + "/lab-orders", "dev.doctor", Map.of("testIds", List.of(ns1))).raw()).contains("lab-already-ordered");

        // the lab desk (reception) sees the waiting tests, urgent ones first, and uploads
        var pending = ok(send("GET", "/api/lab-work/pending", "rita.reception", null)).body();
        assertThat(pending.findValuesAsString("patientName")).contains("Lab Patient");
        assertThat(pending.get(0).get("urgency").asString()).isEqualTo("URGENT");
        String cbcItem = item(order, "Complete blood count").get("id").asString();
        String ns1Item = item(order, "Dengue NS1").get("id").asString();
        String xrayItem = item(order, "X-ray chest").get("id").asString();
        assertThat(upload(cbcItem, "rita.reception", "hello".getBytes(), "x.txt", Map.of("uploadId", "up-00000001")).raw()).contains("lab-file-type");
        assertThat(upload(cbcItem, "rita.reception", PDF, "cbc.pdf", Map.of("uploadId", "bad")).raw()).contains("bad-upload-id");
        assertThat(upload(cbcItem, "pat.pharmacist", PDF, "cbc.pdf", Map.of("uploadId", "up-00000001")).status()).isEqualTo(403);
        var up = ok(upload(cbcItem, "rita.reception", PDF, "CBC report <1>.pdf",
            Map.of("uploadId", "up-00000001", "summary", "Platelets 85,000 (low)", "abnormal", "true", "reportedOn", day().toString()))).body();
        assertThat(up.get("status").asString()).isEqualTo("RESULTED");
        assertThat(up.get("result").get("contentType").asString()).isEqualTo("application/pdf");
        assertThat(up.get("result").get("fileName").asString()).isEqualTo("CBC report 1.pdf");
        var again = ok(upload(cbcItem, "rita.reception", PDF, "cbc.pdf", Map.of("uploadId", "up-00000001"))).body();
        assertThat(again.get("result").get("id").asString()).as("a retried upload is saved once").isEqualTo(up.get("result").get("id").asString());
        ok(upload(ns1Item, "nina.nurse", JPEG, "ns1 photo", Map.of("uploadId", "up-00000002", "summary", "NS1 positive", "abnormal", "true")));
        assertThat(upload(xrayItem, "rita.reception", PDF, "x.pdf", Map.of("uploadId", "up-00000003", "reportedOn", day().plusDays(1).toString())).raw())
            .contains("lab-date-future");

        // EC: a correction keeps the earlier result and needs a reason
        assertThat(upload(cbcItem, "rita.reception", PDF, "cbc2.pdf", Map.of("uploadId", "up-00000004")).raw()).contains("lab-correction-reason");
        var corrected = ok(upload(cbcItem, "rita.reception", PDF, "cbc2.pdf",
            Map.of("uploadId", "up-00000004", "summary", "Platelets 1,85,000", "correctionReason", "Lab sent the wrong patient's report"))).body();
        assertThat(corrected.get("result").get("correctionReason").asString()).isEqualTo("Lab sent the wrong patient's report");
        assertThat(corrected.get("result").get("abnormal").asBoolean()).isFalse();
        assertThat(corrected.get("earlier").size()).isEqualTo(1);

        // the doctor reviews; the reception desk cannot open clinical results
        var toReview = ok(send("GET", "/api/lab-work/to-review", "dev.doctor", null)).body();
        assertThat(toReview.findValuesAsString("testName")).contains("Dengue NS1 antigen", "Complete blood count (CBC)");
        assertThat(toReview.get(0).get("abnormal").asBoolean()).as("abnormal first").isTrue();
        String oldResult = up.get("result").get("id").asString(), newResult = corrected.get("result").get("id").asString();
        assertThat(send("POST", "/api/lab-results/" + oldResult + "/review", "dev.doctor", Map.of()).raw()).contains("lab-result-replaced");
        assertThat(send("POST", "/api/lab-results/" + newResult + "/review", "nina.nurse", Map.of()).status()).isEqualTo(403);
        var reviewed = ok(send("POST", "/api/lab-results/" + newResult + "/review", "dev.doctor", Map.of("comment", "Normal now"))).body();
        assertThat(reviewed.get("result").get("reviewedByName").asString()).isEqualTo("Test dev");
        assertThat(send("POST", "/api/lab-results/" + newResult + "/review", "dev.doctor", Map.of()).raw()).contains("lab-already-reviewed");
        assertThat(ok(send("GET", "/api/lab-work/to-review", "dev.doctor", null)).body().findValuesAsString("resultId")).doesNotContain(newResult);
        var file = ok(send("GET", "/api/lab-results/" + newResult + "/file", "nina.nurse", null));
        assertThat(file.headers().firstValue("Content-Type").orElse("")).startsWith("application/pdf");
        assertThat(file.bytes()).isEqualTo(PDF);
        assertThat(send("GET", "/api/lab-results/" + newResult + "/file", "rita.reception", null).status()).isEqualTo(403);

        // cancel what is still waiting; the visit and the patient's record show it all
        assertThat(send("POST", "/api/lab-items/" + cbcItem + "/cancel", "dev.doctor", Map.of("reason", "x")).raw()).contains("lab-not-open");
        ok(send("POST", "/api/lab-items/" + xrayItem + "/cancel", "dev.doctor", Map.of("reason", "Patient will get it done elsewhere")));
        assertThat(upload(xrayItem, "rita.reception", PDF, "x.pdf", Map.of("uploadId", "up-00000005")).raw()).contains("lab-cancelled");
        var visitOrders = ok(send("GET", "/api/encounters/" + enc + "/lab-orders", "nina.nurse", null)).body();
        assertThat(item(visitOrders.get(0), "X-ray").get("status").asString()).isEqualTo("CANCELLED");
        assertThat(item(visitOrders.get(0), "X-ray").get("cancelReason").asString()).isEqualTo("Patient will get it done elsewhere");
        var record = ok(send("GET", "/api/patients/" + p + "/lab-results", "dev.doctor", null)).body();
        assertThat(record.findValuesAsString("testName")).containsExactlyInAnyOrder("Complete blood count (CBC)", "Dengue NS1 antigen");
        assertThat(send("GET", "/api/patients/" + p + "/lab-results", "rita.reception", null).status()).isEqualTo(403);
        assertThat(ok(send("GET", "/api/lab-work/pending", "rita.reception", null)).body().findValuesAsString("encounterId")).doesNotContain(enc);

        // stored once, audited, never changed
        assertThat(app.sql("SELECT string_agg(DISTINCT action, ',' ORDER BY action) FROM audit_event WHERE action LIKE 'lab.%' AND details->>'patient' = ?")
            .param(p).query(String.class).single()).contains("lab.ordered", "lab.result_opened", "lab.result_reviewed");
        assertThatThrownBy(() -> app.sql("UPDATE lab_result SET summary = 'x'").update()).rootCause().hasMessageContaining("permission denied");
        assertThatThrownBy(() -> app.sql("DELETE FROM lab_order_item").update()).rootCause().hasMessageContaining("permission denied");
    }

    @Test void theTestListIsKeptByAdminsAndTooLargeFilesAreRefused() throws Exception {
        String code = "T" + UUID.randomUUID().toString().substring(0, 6).toUpperCase(Locale.ROOT);
        var body = new HashMap<String, Object>(Map.of("code", code.toLowerCase(Locale.ROOT), "name", "Vitamin B12", "category", "BLOOD", "sample", "Serum"));
        assertThat(send("POST", "/api/lab-tests", "dev.doctor", body).status()).isEqualTo(403);
        var t = ok(send("POST", "/api/lab-tests", "ajay.admin", body)).body();
        assertThat(t.get("code").asString()).isEqualTo(code);
        assertThat(send("POST", "/api/lab-tests", "omkar.owner", body).raw()).contains("lab-test-exists");
        var off = new HashMap<>(body);
        off.put("active", false);
        off.put("version", 1);
        off.put("code", "OTHER1");
        assertThat(send("PUT", "/api/lab-tests/" + t.get("id").asString(), "ajay.admin", off).raw()).contains("lab-code-fixed");
        off.put("code", code);
        assertThat(ok(send("PUT", "/api/lab-tests/" + t.get("id").asString(), "ajay.admin", off)).body().get("active").asBoolean()).isFalse();
        String enc = visit(patient("Off Test"));
        assertThat(send("POST", "/api/encounters/" + enc + "/lab-orders", "dev.doctor", Map.of("testIds", List.of(t.get("id").asString()))).raw())
            .contains("lab-test-inactive");
        var order = ok(send("POST", "/api/encounters/" + enc + "/lab-orders", "dev.doctor", Map.of("testIds", List.of(test("TSH"))))).body();
        byte[] big = new byte[10 * 1024 * 1024 + 10];
        System.arraycopy(PDF, 0, big, 0, PDF.length);
        var tooBig = upload(order.get("items").get(0).get("id").asString(), "rita.reception", big, "big.pdf", Map.of("uploadId", "up-big-0001"));
        assertThat(tooBig.status()).isIn(413, 422);
        assertThat(tooBig.raw()).containsAnyOf("too-large", "lab-file-too-large");
        assertThat(send("GET", "/api/lab-tests?q=" + code, "rita.reception", null).status()).as("the desk reads the list").isEqualTo(200);
        assertThat(send("GET", "/api/lab-tests", "pat.pharmacist", null).status()).isEqualTo(403);
    }
}
