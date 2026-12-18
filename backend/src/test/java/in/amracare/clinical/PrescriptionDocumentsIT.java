package in.amracare.clinical;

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
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * DEV-032 done-when: the patient receives the prescription PDF in their chosen language. Real HTTP and database;
 * Gotenberg is replaced by a stand-in (the real rendering is checked by PrescriptionPdfIT against an approved image).
 */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class PrescriptionDocumentsIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired TestClock.Settable clock;
    @Autowired NumberSeries numbers;
    @MockitoBean Documents documents;
    final HttpClient http = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    static final String A = TestData.FACILITY_A.toString();
    static final byte[] FAKE = "%PDF-1.7 stand-in".getBytes(StandardCharsets.US_ASCII);
    static int phone = 0;
    static JdbcClient app;

    @BeforeEach void setUp() throws Exception {
        TestData.ensureSeeded();
        for (var s : Map.of("mrn", "TA1", "mrn-temp", "TT1").entrySet()) {
            try { numbers.configure(TestData.TENANT_A, TestData.FACILITY_A, s.getKey(), s.getValue()); }
            catch (UserError e) { if (!e.code().equals("series-exists")) throw e; }
        }
        clock.setIst(LocalDate.now(ZoneId.of("Asia/Kolkata")).plusWeeks(9).with(DayOfWeek.WEDNESDAY).atTime(10, 5));
        if (app == null) app = JdbcClient.create(new SingleConnectionDataSource(DatabaseIT.jdbcUrl(), "amracare_app", "amracare", true));
        app.sql("SELECT set_config('app.tenant_id', ?, false)").param(TestData.TENANT_A.toString()).query(String.class).single();
        ok(send("POST", "/api/drugs/starter", "ajay.admin", null));
        when(documents.prescription(any(RxSheet.class), any(Lang.class))).thenAnswer(i ->
            new RenderedDocument(FAKE, "prescription", 2, ((Lang) i.getArgument(1)).code(), "a".repeat(64)));
    }
    @AfterEach void tearDown() { clock.reset(); }

    record Res(int status, JsonNode body, String raw, byte[] bytes, HttpHeaders headers) {}
    Res send(String method, String path, String token, Object body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "application/json").header("X-Facility-Id", A);
        if (token != null) b.header("Authorization", "Bearer " + token);
        if (!method.equals("GET")) b.header("Idempotency-Key", "k-" + UUID.randomUUID());
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        var r = http.send(b.build(), HttpResponse.BodyHandlers.ofByteArray());
        String raw = new String(r.body(), StandardCharsets.UTF_8);
        boolean isJson = r.headers().firstValue("Content-Type").orElse("").contains("json") && !raw.isBlank();
        return new Res(r.statusCode(), isJson ? json.readTree(raw) : null, raw, r.body(), r.headers());
    }
    Res ok(Res r) { assertThat(r.status()).as(r.raw()).isBetween(200, 201); return r; }

    LocalDate day() { return LocalDate.ofInstant(clock.instant(), ZoneId.of("Asia/Kolkata")); }
    String visit(String patient) throws Exception {
        var d = ok(send("POST", "/api/doctors", "ajay.admin", Map.of("fullName", "Dr. Pdf " + UUID.randomUUID().toString().substring(0, 6),
            "specialty", "Paediatrics", "qualification", "MBBS, DCH", "registrationNumber", "MMC 2015/01/77")));
        var r = ok(send("POST", "/api/schedule-rules", "ajay.admin", Map.of("doctorId", d.body().get("id").asString(), "facilityId", A,
            "weekday", day().getDayOfWeek().getValue(), "start", "10:00", "end", "13:00", "slotMinutes", 10, "validFrom", day().toString())));
        String key = "R:" + r.body().get("id").asString() + ":" + day();
        String t = ok(send("POST", "/api/queue/tokens", "rita.reception", Map.of("sessionKey", key, "patientId", patient))).body().get("id").asString();
        return ok(send("POST", "/api/encounters", "dev.doctor", Map.of("tokenId", t))).body().get("id").asString();
    }
    String patient(String name, String lang, boolean withPhone) throws Exception {
        var body = new HashMap<String, Object>(Map.of("fullName", name, "sex", "MALE", "ageYears", 4, "preferredLanguage", lang,
            "confirmedNew", true, "allergies", List.of("Penicillin")));
        if (withPhone) body.put("phone", "98040" + String.format("%05d", ++phone));
        return ok(send("POST", "/api/patients", "rita.reception", body)).body().get("id").asString();
    }
    String drug(String label) throws Exception {
        var found = ok(send("GET", "/api/drugs?limit=50&q=" + URLEncoder.encode(label.split(" ")[0], StandardCharsets.UTF_8), "dev.doctor", null)).body();
        for (var d : found) if (d.get("label").asString().equals(label)) return d.get("id").asString();
        throw new AssertionError(label);
    }
    Res sign(String enc, List<Map<String, Object>> items, String reason, int base) throws Exception {
        var m = new HashMap<String, Object>(Map.of("items", items, "sign", true, "baseVersion", base));
        if (reason != null) m.put("reason", reason);
        return send("POST", "/api/encounters/" + enc + "/prescription", "dev.doctor", m);
    }
    /** The messages of a template for a patient, oldest first (the automatic send runs after the signing transaction). */
    List<Map<String, String>> messages(String patient, String template, int atLeast) throws Exception {
        for (int i = 0; i < 100; i++) {
            var rows = app.sql("SELECT language, params::text FROM notification_message WHERE patient_id = ?::uuid AND template_code = ? ORDER BY created_at, id")
                .params(patient, template).query((rs, n) -> Map.of("language", rs.getString(1), "params", rs.getString(2))).list();
            if (rows.size() >= atLeast) return rows;
            Thread.sleep(100);
        }
        throw new AssertionError("no " + template + " message for " + patient);
    }
    static String code(Map<String, String> message) {
        String params = message.get("params");
        int i = params.indexOf("/api/rx/");
        return params.substring(i + 8, i + 8 + 43);
    }

    @Test void thePatientGetsALinkToTheSignedPrescriptionInTheirLanguage() throws Exception {
        String p = patient("आरव पाटील", "mr", true);
        String enc = visit(p);
        ok(send("POST", "/api/vitals", "nina.nurse", Map.of("patientId", p, "weightKg", 15, "pulse", 112)));
        ok(send("POST", "/api/encounters/" + enc + "/note", "dev.doctor", Map.of("text", Map.of("diagnosis", "Acute otitis media", "followUp", "5 दिवसांनी"),
            "sign", true, "baseVersion", 0)));
        String syrup = drug("Amoxicillin 250 mg/5 ml syrup"), pcm = drug("Paracetamol 250 mg/5 ml syrup");
        ok(sign(enc, List.of(Map.of("drugId", syrup, "dose", 5, "frequency", "BD", "durationDays", 7, "timing", "AFTER_FOOD",
            "overrideReason", "No reaction to amoxicillin last year"), Map.of("drugId", pcm, "dose", 5, "frequency", "SOS", "durationDays", 3)), null, 0));

        var ready = messages(p, "rx.ready", 1);
        assertThat(ready.getFirst().get("language")).isEqualTo("mr");
        assertThat(ready.getFirst().get("params")).contains("\"doctor\": \"Dr. Pdf", "http://localhost:5173/api/rx/");
        var sheet = ArgumentCaptor.forClass(RxSheet.class);
        verify(documents, timeout(5000)).prescription(sheet.capture(), eq(Lang.MR));
        RxSheet s = sheet.getValue();
        assertThat(s.version()).isEqualTo(1);
        assertThat(s.patient().name()).isEqualTo("आरव पाटील");
        assertThat(s.patient().sex()).isEqualTo("M");
        assertThat(s.doctor().qualification()).isEqualTo("MBBS, DCH");
        assertThat(s.doctor().registrationNo()).isEqualTo("MMC 2015/01/77");
        assertThat(s.doctor().signedBy()).isEqualTo("Test dev");
        assertThat(s.diagnosis()).isEqualTo("Acute otitis media");
        assertThat(s.followUp()).isEqualTo("5 दिवसांनी");
        assertThat(s.vitals().pulse()).isEqualTo(112);
        assertThat(s.vitals().weightKg()).isEqualByComparingTo("15");
        assertThat(s.token()).isEqualTo(1);
        assertThat(s.careTime()).isEqualTo(clock.instant().atZone(ZoneId.of("Asia/Kolkata")).toLocalDateTime());
        assertThat(s.items().getFirst()).satisfies(i -> {
            assertThat(i.medicine()).isEqualTo("Amoxicillin");
            assertThat(i.strength()).isEqualTo("250 mg/5 ml");
            assertThat(i.overridden()).containsExactly("ALLERGY_CLASS");
            assertThat(i.overrideReason()).isEqualTo("No reaction to amoxicillin last year");
        });
        assertThat(s.items().get(1).overridden()).isEmpty();

        // the link works without signing in, says nothing when wrong, and is audited
        String code = code(ready.getFirst());
        var opened = send("GET", "/api/rx/" + code, null, null);
        assertThat(opened.status()).isEqualTo(200);
        assertThat(opened.headers().firstValue("Content-Type").orElse("")).startsWith("application/pdf");
        assertThat(opened.headers().firstValue("Cache-Control").orElse("")).isEqualTo("no-store");
        assertThat(opened.bytes()).isEqualTo(FAKE);
        assertThat(send("GET", "/api/rx/" + "A".repeat(43), null, null).status()).isEqualTo(404);
        assertThat(send("GET", "/api/rx/short", null, null).status()).isEqualTo(404);
        assertThat(app.sql("SELECT count(*) FROM audit_event WHERE action = 'prescription.link_opened'").query(Integer.class).single()).isPositive();

        // EC-19 for the patient: a change sends the new version with "use only the new one"
        clock.advance(Duration.ofHours(20));
        ok(sign(enc, List.of(Map.of("drugId", syrup, "dose", 5, "frequency", "TDS", "durationDays", 7, "timing", "AFTER_FOOD",
            "overrideReason", "No reaction to amoxicillin last year")), "Ear pain worse", 1));
        var updated = messages(p, "rx.updated", 1);
        assertThat(updated.getFirst().get("language")).isEqualTo("mr");
        verify(documents, timeout(5000).times(2)).prescription(sheet.capture(), eq(Lang.MR));
        assertThat(sheet.getValue().version()).isEqualTo(2);
        assertThat(sheet.getValue().revisionReason()).isEqualTo("Ear pain worse");
        assertThat(sheet.getValue().items()).hasSize(1);
        assertThat(send("GET", "/api/rx/" + code, null, null).bytes()).as("the first link still opens version 1").isEqualTo(FAKE);

        // staff print in any language (made once, then kept) and send again; a month later the links stop working
        var pdf = send("GET", "/api/encounters/" + enc + "/prescription/pdf?lang=en", "dev.doctor", null);
        assertThat(pdf.status()).isEqualTo(200);
        assertThat(pdf.headers().firstValue("Content-Disposition").orElse("")).contains("prescription-RX-");
        assertThat(send("GET", "/api/encounters/" + enc + "/prescription/pdf?lang=en&version=1", "nina.nurse", null).status()).isEqualTo(200);
        assertThat(send("GET", "/api/encounters/" + enc + "/prescription/pdf?lang=en", "dev.doctor", null).status()).isEqualTo(200);
        verify(documents, times(2)).prescription(any(RxSheet.class), eq(Lang.EN));   // v3 (in force) and v1 in English, each once
        assertThat(send("GET", "/api/encounters/" + enc + "/prescription/pdf?lang=fr", "dev.doctor", null).status()).isEqualTo(400);
        assertThat(send("GET", "/api/encounters/" + enc + "/prescription/pdf", "rita.reception", null).status()).isEqualTo(403);
        var again = ok(send("POST", "/api/encounters/" + enc + "/prescription/send", "dev.doctor", null)).body();
        assertThat(again.get("sentBy").asString()).isEqualTo("dev");
        assertThat(again.get("language").asString()).isEqualTo("mr");
        var shares = ok(send("GET", "/api/encounters/" + enc + "/prescription/shares", "dev.doctor", null)).body();
        assertThat(shares.findValuesAsString("sentBy")).containsExactly("dev", "system", "system");
        assertThat(send("POST", "/api/encounters/" + enc + "/prescription/send", "nina.nurse", null).status()).isEqualTo(403);

        clock.advance(Duration.ofDays(31));
        assertThat(send("GET", "/api/rx/" + code, null, null).status()).isEqualTo(404);
        assertThatThrownBy(() -> app.sql("UPDATE prescription_link SET expires_at = now() + interval '1 year'").update())
            .rootCause().hasMessageContaining("permission denied");
        assertThatThrownBy(() -> app.sql("DELETE FROM prescription_document").update()).rootCause().hasMessageContaining("permission denied");
    }

    @Test void withoutAPhoneThePdfIsKeptForPrintingAndNothingIsSent() throws Exception {
        String p = patient("No Phone", "hi", false);
        String enc = visit(p);
        assertThat(send("GET", "/api/encounters/" + enc + "/prescription/pdf", "dev.doctor", null).raw()).contains("prescription-not-found");
        String cet = drug("Cetirizine 5 mg/5 ml syrup");
        ok(send("POST", "/api/encounters/" + enc + "/prescription", "dev.doctor",
            Map.of("items", List.of(Map.of("drugId", cet, "dose", 2.5, "frequency", "HS", "durationDays", 5)), "sign", false, "baseVersion", 0)));
        assertThat(send("GET", "/api/encounters/" + enc + "/prescription/pdf", "dev.doctor", null).raw()).contains("prescription-not-signed");
        ok(send("POST", "/api/encounters/" + enc + "/prescription", "dev.doctor",
            Map.of("items", List.of(Map.of("drugId", cet, "dose", 2.5, "frequency", "HS", "durationDays", 5)), "sign", true, "baseVersion", 1)));
        verify(documents, timeout(5000)).prescription(any(RxSheet.class), eq(Lang.HI));
        assertThat(send("POST", "/api/encounters/" + enc + "/prescription/send", "dev.doctor", null).raw()).contains("no-phone");
        assertThat(app.sql("SELECT count(*) FROM notification_message WHERE patient_id = ?::uuid AND template_code LIKE 'rx.%'").param(p)
            .query(Integer.class).single()).isZero();
        assertThat(ok(send("GET", "/api/encounters/" + enc + "/prescription/pdf", "dev.doctor", null)).bytes()).isEqualTo(FAKE);
    }
}
