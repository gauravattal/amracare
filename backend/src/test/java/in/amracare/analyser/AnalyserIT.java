package in.amracare.analyser;

import in.amracare.billing.FakePaymentGateway;
import in.amracare.documents.Documents;
import in.amracare.documents.RenderedDocument;
import in.amracare.documents.RxSheet;
import in.amracare.documents.LabReportSheet;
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

/** DEV-096 done-when: one analyser model sends results end to end (handbook 9bl): a Mindray BC-5150 HL7 message goes
 *  through the real lab bridge (tools/lab-bridge, over MLLP) to AmraCare, is acknowledged, and becomes the test's result
 *  for the doctor to review; a sample id that matches nothing waits to be attached by hand. */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class AnalyserIT extends DatabaseIT {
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
    final List<LabReportSheet> reports = Collections.synchronizedList(new ArrayList<>());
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
        when(documents.labReport(any(LabReportSheet.class), any(Lang.class))).thenAnswer(i -> {
            reports.add(i.getArgument(0));
            return new RenderedDocument(FAKE, "lab-report", 1, "en", "a".repeat(64));
        });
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

    String test(String code) throws Exception {
        for (var t : ok(send("GET", "/api/lab-tests?limit=100&q=" + URLEncoder.encode(code, StandardCharsets.UTF_8), "dev.doctor", null)).body())
            if (t.get("code").asString().equals(code)) return id(t);
        throw new AssertionError(code);
    }
    String sampleOf(String itemId) throws Exception {
        for (var w : ok(send("GET", "/api/lab-work/pending", "rita.reception", null)).body()) if (w.get("itemId").asString().equals(itemId)) return w.get("sampleId").asString();
        throw new AssertionError("no pending " + itemId);
    }
    static String message(String sample, String control) throws Exception {
        return new org.springframework.core.io.ClassPathResource("analyser/mindray-bc5150-oru.hl7").getContentAsString(StandardCharsets.ISO_8859_1)
            .replace("%SAMPLE%", sample).replace("|1001|", "|" + control + "|");
    }
    /** MLLP: <VT>message<FS><CR>; returns the acknowledgement. */
    static String mllp(int port, String msg) throws Exception {
        try (var s = new java.net.Socket("127.0.0.1", port)) {
            s.setSoTimeout(20000);
            s.getOutputStream().write(("\u000b" + msg + "\u001c\r").getBytes(StandardCharsets.UTF_8));
            var in = s.getInputStream();
            var out = new ByteArrayOutputStream();
            int c;
            while ((c = in.read()) != -1) { out.write(c); if (c == 0x0d && out.size() > 2 && out.toByteArray()[out.size() - 2] == 0x1c) break; }
            return out.toString(StandardCharsets.UTF_8);
        }
    }
    static int freePort() throws Exception { try (var s = new java.net.ServerSocket(0)) { return s.getLocalPort(); } }

    @Test void aMindrayMessageGoesThroughTheBridgeAndBecomesTheResult() throws Exception {
        String p = id(ok(send("POST", "/api/patients", "rita.reception", Map.of("fullName", "Rekha Thakare", "sex", "FEMALE", "ageYears", 38,
            "phone", digits, "confirmedNew", true))).body());
        String enc = visit(p);
        var order = ok(send("POST", "/api/encounters/" + enc + "/lab-orders", "dev.doctor", Map.of("testIds", List.of(test("CBC"))))).body();
        String item = id(order.get("items").get(0));
        String sample = sampleOf(item);
        assertThat(sample).matches("[0-9A-F]{10}");

        // the admin adds the analyser; the key is shown once and kept only as its SHA-256
        assertThat(send("POST", "/api/lab-analysers", "rita.reception", Map.of("name", "Haematology", "model", "Mindray BC-5150", "protocol", "HL7")).status()).isEqualTo(403);
        var added = ok(send("POST", "/api/lab-analysers", "ajay.admin", Map.of("name", "Haematology " + digits, "model", "Mindray BC-5150", "protocol", "HL7"))).body();
        String key = added.get("key").asString();
        assertThat(app.sql("SELECT count(*) FROM lab_analyser_key WHERE key_hash = ?").param(Analysers.sha256(key)).query(Long.class).single()).isEqualTo(1);
        assertThat(app.sql("SELECT count(*) FROM lab_analyser_key WHERE key_hash = ?").param(key).query(Long.class).single()).isZero();

        // the real bridge, on a free port, sending to this server
        int bridgePort = freePort();
        var spool = java.nio.file.Files.createTempDirectory("bridge");
        var bridge = new ProcessBuilder("python3", "../tools/lab-bridge/bridge.py", "--protocol", "hl7", "--listen", "127.0.0.1:" + bridgePort,
            "--url", "http://localhost:" + port, "--key", key, "--spool", spool.toString()).redirectErrorStream(true).start();
        try {
            for (int i = 0; i < 100; i++) { try (var s = new java.net.Socket("127.0.0.1", bridgePort)) { break; } catch (java.io.IOException e) { Thread.sleep(100); } }
            String ack = mllp(bridgePort, message(sample, "7001"));
            assertThat(ack).contains("MSA|AA|7001");

            // the test has its result, flagged abnormal, for the doctor to review
            var mine = ok(send("GET", "/api/encounters/" + enc + "/lab-orders", "dev.doctor", null)).body().get(0).get("items").get(0);
            assertThat(mine.get("status").asString()).isEqualTo("RESULTED");
            assertThat(mine.get("result").get("summary").asString()).isEqualTo("WBC 7.12 10*3/uL; HGB 10.2 g/dL (L); PLT 85 10*3/uL (L)");
            assertThat(mine.get("result").get("abnormal").asBoolean()).isTrue();
            assertThat(mine.get("result").get("contentType").asString()).isEqualTo("application/pdf");
            assertThat(ok(send("GET", "/api/lab-work/to-review", "dev.doctor", null)).body().findValuesAsString("itemId")).contains(item);
            var sheet = reports.getLast();
            assertThat(sheet.sampleId()).isEqualTo(sample);
            assertThat(sheet.patient().name()).isEqualTo("Rekha Thakare");
            assertThat(sheet.rows()).extracting(LabReportSheet.Row::flag).containsExactly("", "L", "L");

            // the analyser sends it again: still one result
            assertThat(mllp(bridgePort, message(sample, "7001"))).contains("MSA|AA|7001");
            assertThat(app.sql("SELECT count(*) FROM lab_result WHERE order_item_id = ?::uuid").param(item).query(Long.class).single()).isEqualTo(1);

            // a sample id that matches no test waits on the lab desk, and is attached by hand
            var order2 = ok(send("POST", "/api/encounters/" + enc + "/lab-orders", "dev.doctor", Map.of("testIds", List.of(test("ESR"))))).body();
            String item2 = id(order2.get("items").get(0));
            assertThat(mllp(bridgePort, message("FFFFFFFFFF", "7002"))).contains("MSA|AA|7002");
            var waiting = ok(send("GET", "/api/lab-analysers/unmatched", "rita.reception", null)).body();
            JsonNode mineWaiting = null;
            for (var w : waiting) if (w.get("sampleId").asString().equals("FFFFFFFFFF")) mineWaiting = w;
            assertThat(mineWaiting).isNotNull();
            assertThat(send("POST", "/api/lab-analysers/unmatched/" + id(mineWaiting) + "/attach", "rita.reception", Map.of("sampleId", "ABABABABAB")).raw()).contains("sample-not-found");
            ok(send("POST", "/api/lab-analysers/unmatched/" + id(mineWaiting) + "/attach", "rita.reception", Map.of("sampleId", sampleOf(item2))));
            assertThat(app.sql("SELECT count(*) FROM lab_result WHERE order_item_id = ?::uuid").param(item2).query(Long.class).single()).isEqualTo(1);
            for (var w : ok(send("GET", "/api/lab-analysers/unmatched", "rita.reception", null)).body()) assertThat(w.get("id").asString()).isNotEqualTo(id(mineWaiting));
        } finally {
            bridge.destroy();
        }

        // an unknown key, or a switched-off analyser, is refused
        var raw = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/lab-bridge/messages")).header("Content-Type", "text/plain")
            .header("X-Analyser-Key", "an_wrongwrongwrongwrong").POST(HttpRequest.BodyPublishers.ofString(message(sample, "7003"))).build();
        assertThat(http.send(raw, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(401);
        ok(send("POST", "/api/lab-analysers/" + id(added.get("analyser")) + "/off", "ajay.admin", null));
        var off = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/lab-bridge/messages")).header("Content-Type", "text/plain")
            .header("X-Analyser-Key", key).POST(HttpRequest.BodyPublishers.ofString(message(sample, "7004"))).build();
        assertThat(http.send(off, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(401);
        assertThat(app.sql("SELECT count(*) FROM lab_analyser_message WHERE raw LIKE ?").param("%" + sample + "%").query(Long.class).single()).isEqualTo(2);
    }
}
