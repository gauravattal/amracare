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

/** DEV-059 done-when: EC-34, discharge against medical advice, absconding and death (handbook 9as). */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class DischargesIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired TestClock.Settable clock;
    @Autowired BedChargeJob job;
    @Autowired Notifications notifications;
    @Autowired PlatformTransactionManager txm;
    @Autowired JdbcClient jdbc;
    @Autowired in.amracare.numbering.NumberSeries numbers;
    @MockitoSpyBean Documents documents;   // the PDF step only (Gotenberg is not here); the HTML is the real template
    final HttpClient http = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    static final String A = TestData.FACILITY_A.toString();
    final String run = UUID.randomUUID().toString().substring(0, 6).toUpperCase(Locale.ROOT);
    static JdbcClient app;
    static int n;

    @BeforeEach void setUp() {
        TestData.ensureSeeded();
        for (var s : Map.of("mrn", "TA1", "mrn-temp", "TT1").entrySet()) {
            try { numbers.configure(TestData.TENANT_A, TestData.FACILITY_A, s.getKey(), s.getValue()); }
            catch (in.amracare.shared.UserError e) { if (!e.code().equals("series-exists")) throw e; }
        }
        if (app == null) app = JdbcClient.create(new SingleConnectionDataSource(DatabaseIT.jdbcUrl(), "amracare_app", "amracare", true));
        app.sql("SELECT set_config('app.tenant_id', ?, false)").param(TestData.TENANT_A.toString()).query(String.class).single();
        clock.setIst(LocalDateTime.of(2027, 9, 6, 10, 0));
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

    record Stay(String admission, String patient, String bed) {}
    Stay admit(String name) throws Exception {
        String item = id(ok(send("POST", "/api/charge-items", "ajay.admin", Map.of("code", "DC" + run + (++n), "name", "Dis bed " + run + n, "kind", "ROOM", "price", "1500", "taxCategory", "EXEMPT"))).body());
        String cls = id(ok(send("POST", "/api/bed-classes", "ajay.admin", Map.of("name", "Dis " + run + n, "chargeItemId", item))).body());
        String w = id(ok(send("POST", "/api/wards", "ajay.admin", Map.of("name", "Discharge ward " + run + n, "kind", "GENERAL"))).body());
        String bed = id(ok(send("POST", "/api/wards/" + w + "/beds", "ajay.admin", Map.of("bedClassId", cls, "codes", List.of("X1")))).body().get("beds").get(0));
        String doc = id(ok(send("POST", "/api/doctors", "ajay.admin", Map.of("fullName", "Dr. Discharge " + run + n, "specialty", "General Medicine"))).body());
        String p = id(ok(send("POST", "/api/patients", "rita.reception", Map.of("fullName", name + " " + run, "sex", "MALE", "ageYears", 70,
            "phone", "98078" + String.format("%05d", (System.nanoTime() / 1000 + n) % 100000), "confirmedNew", true))).body());
        String adm = id(ok(send("POST", "/api/admissions", "rita.reception", Map.of("patientId", p, "bedId", bed, "doctorId", doc, "reason", "Breathlessness"))).body());
        return new Stay(adm, p, bed);
    }
    JsonNode discharge(String adm) throws Exception { return ok(send("GET", "/api/admissions/" + adm + "/discharge", "dev.doctor", null)).body(); }
    Map<String, Object> sign(String type, Map<String, Object> body, String at, int version) { return Map.of("type", type, "body", body, "dischargedAt", at, "version", version); }
    String html(String adm, String kind) throws Exception { return ok(send("GET", "/api/admissions/" + adm + "/discharge/documents/" + kind + ".html", "dev.doctor", null)).raw(); }

    @Test void ec34DischargeAgainstMedicalAdvice() throws Exception {
        Stay s = admit("Ganesh Ingle");
        // a draft first; then signing checks what this type needs
        var d = ok(send("PUT", "/api/admissions/" + s.admission() + "/discharge/draft", "dev.doctor",
            Map.of("type", "DAMA", "body", Map.of("diagnosis", "Community-acquired pneumonia"), "version", 0))).body();
        assertThat(d.get("version").asInt()).isEqualTo(1);
        assertThat(d.get("signed").asBoolean()).isFalse();
        assertThat(send("PUT", "/api/admissions/" + s.admission() + "/discharge/draft", "dev.doctor",
            Map.of("type", "DAMA", "body", Map.of(), "version", 0)).raw()).contains("discharge-changed");
        assertThat(send("POST", "/api/admissions/" + s.admission() + "/discharge/sign", "dev.doctor",
            sign("DAMA", Map.of("diagnosis", "Pneumonia"), "2027-09-06T04:30:00Z", 1)).raw()).contains("discharge-incomplete").contains("risksExplained");
        assertThat(send("POST", "/api/admissions/" + s.admission() + "/discharge/sign", "nina.nurse",
            sign("DAMA", Map.of(), "2027-09-06T04:30:00Z", 1)).status()).isEqualTo(403);

        var body = Map.<String, Object>of("diagnosis", "Community-acquired pneumonia", "conditionAtDischarge", "Breathless at rest, SpO2 89% on room air",
            "damaReason", "Family wants to take him to their village", "risksExplained", "Low oxygen may worsen; risk to life without oxygen and antibiotics",
            "takenBy", "Suresh Ingle", "takenByRelation", "Son", "witness", "Sister Nisha Pawar");
        var signed = ok(send("POST", "/api/admissions/" + s.admission() + "/discharge/sign", "dev.doctor", sign("DAMA", body, "2027-09-06T04:30:00Z", 1))).body();
        assertThat(signed.get("signed").asBoolean()).isTrue();
        assertThat(signed.get("documents").findValuesAsString("kind")).containsExactly("SUMMARY", "DAMA_DECLARATION");
        // discharged: the stay closed, the bed to cleaning
        var adm = ok(send("GET", "/api/admissions/" + s.admission(), "rita.reception", null)).body();
        assertThat(adm.get("status").asString()).isEqualTo("DISCHARGED");
        assertThat(app.sql("SELECT status FROM bed WHERE id = ?::uuid").param(s.bed()).query(String.class).single()).isEqualTo("CLEANING");
        assertThat(app.sql("SELECT discharge_type FROM admission WHERE id = ?::uuid").param(s.admission()).query(String.class).single()).isEqualTo("DAMA");

        // its own documents: the declaration names who took the patient, the witness and the risks; not an absconding report
        String decl = html(s.admission(), "DAMA_DECLARATION");
        assertThat(decl).contains("Discharge against medical advice: declaration").contains("Suresh Ingle (Son)").contains("Sister Nisha Pawar")
            .contains("Against the advice of the doctors").contains("risk to life without oxygen").doesNotContain("<script");
        assertThat(html(s.admission(), "SUMMARY")).contains("Discharge summary").contains("Against medical advice").contains("Family wants to take him");
        assertThat(send("GET", "/api/admissions/" + s.admission() + "/discharge/documents/ABSCONDING_REPORT.html", "dev.doctor", null).raw()).contains("discharge-document-not-for-type");
        assertThat(send("GET", "/api/admissions/" + s.admission() + "/discharge/documents/DAMA_DECLARATION.html?lang=mr", "dev.doctor", null).raw())
            .contains("वैद्यकीय सल्ल्याविरुद्ध डिस्चार्ज");
        var pdf = send("GET", "/api/admissions/" + s.admission() + "/discharge/documents/SUMMARY.pdf?lang=hi", "nina.nurse", null);
        assertThat(pdf.status()).isEqualTo(200);
        assertThat(pdf.raw()).startsWith("%PDF");
        assertThat(send("GET", "/api/admissions/" + s.admission() + "/discharge", "rita.reception", null).status()).isEqualTo(403);

        // signed once: never again, never changed
        assertThat(send("POST", "/api/admissions/" + s.admission() + "/discharge/sign", "dev.doctor", sign("NORMAL", body, "2027-09-06T04:30:00Z", 2)).raw()).contains("admission-closed");
        assertThat(catchThrowable(() -> app.sql("UPDATE discharge_summary_version SET body = '{}' WHERE admission_id = ?::uuid").param(s.admission()).update())).isNotNull();
        assertThat(catchThrowable(() -> app.sql("DELETE FROM discharge_summary_version WHERE admission_id = ?::uuid").param(s.admission()).update())).isNotNull();
    }

    @Test void ec34Absconding() throws Exception {
        Stay s = admit("Ramesh Gawande");
        var body = Map.<String, Object>of("lastSeenAt", "Bed X1 at 06:15 during the morning round", "noticedBy", "Sister Asha More at the 08:00 round",
            "searchDone", "Ward, toilets, canteen and the gate checked", "informed", "Son by phone at 08:40; Rajapeth police station informed at 09:10",
            "diagnosis", "Alcohol withdrawal");
        var signed = ok(send("POST", "/api/admissions/" + s.admission() + "/discharge/sign", "dev.doctor", sign("ABSCONDED", body, "2027-09-06T04:31:27.5Z", 0))).body();
        assertThat(signed.get("documents").findValuesAsString("kind")).containsExactly("ABSCONDING_REPORT");
        assertThat(signed.get("dischargedAt").asString()).isEqualTo("2027-09-06T04:31:00Z");   // seconds sent: kept to the minute, as bed stays are
        String report = html(s.admission(), "ABSCONDING_REPORT");
        assertThat(report).contains("Report of a patient who left without discharge").contains("Found missing").contains("Rajapeth police station").contains("Sister Asha More");
        assertThat(send("GET", "/api/admissions/" + s.admission() + "/discharge/documents/SUMMARY.html", "dev.doctor", null).raw()).contains("discharge-document-not-for-type");
        // the patient was not deceased: messages still go
        assertThat(app.sql("SELECT deceased_at IS NULL FROM patient WHERE id = ?::uuid").param(s.patient()).query(Boolean.class).single()).isTrue();
        // a time before admission or in the future is refused
        Stay t = admit("Later Patient");
        assertThat(send("POST", "/api/admissions/" + t.admission() + "/discharge/sign", "dev.doctor", sign("ABSCONDED", body, "2027-09-01T00:00:00Z", 0)).raw()).contains("discharge-before-admission");
        assertThat(send("POST", "/api/admissions/" + t.admission() + "/discharge/sign", "dev.doctor", sign("ABSCONDED", body, "2027-09-07T00:00:00Z", 0)).raw()).contains("discharge-in-future");
    }

    @Test void ec34DeathSetsThePatientDeceasedAndStopsEveryMessage() throws Exception {
        clock.setIst(LocalDateTime.of(2027, 9, 6, 20, 0));
        Stay s = admit("Vasant Kolhe");
        // a future appointment, and a family link
        String doctor = app.sql("SELECT doctor_id::text FROM admission WHERE id = ?::uuid").param(s.admission()).query(String.class).single();
        app.sql("""
            INSERT INTO appointment (id, tenant_id, facility_id, doctor_id, patient_id, session_key, session_date, slot_start, slot_minutes, source, booked_at, booked_by)
            VALUES (gen_random_uuid(), ?::uuid, ?::uuid, ?::uuid, ?::uuid, 'k-' || gen_random_uuid(), DATE '2027-09-20', TIMESTAMP '2027-09-20 10:00', 10, 'DESK', now(), 'rita')""")
            .params(TestData.TENANT_A.toString(), A, doctor, s.patient()).update();
        String fb = ok(send("GET", "/api/settings/notifications", "ajay.admin", null)).body().get("fallback").asString();
        ok(send("PUT", "/api/settings/notifications", "ajay.admin", Map.of("fallback", "WHATSAPP_SMS")));
        ok(send("POST", "/api/admissions/" + s.admission() + "/family-links", "rita.reception", Map.of("phone", "+919807912345", "language", "en")));
        ok(send("PUT", "/api/settings/notifications", "ajay.admin", Map.of("fallback", fb)));

        // the patient dies at 23:50; the death is recorded the next morning, after day 2 was charged at midnight
        clock.setIst(LocalDateTime.of(2027, 9, 7, 0, 5));
        job.runFor(TestData.TENANT_A);
        clock.setIst(LocalDateTime.of(2027, 9, 7, 8, 30));
        assertThat(send("POST", "/api/admissions/" + s.admission() + "/discharge/sign", "dev.doctor",
            sign("DEATH", Map.of("diagnosis", "Acute myocardial infarction"), "2027-09-06T18:20:00Z", 0)).raw()).contains("discharge-incomplete").contains("causeImmediate");
        var body = Map.<String, Object>of("diagnosis", "Acute anterior wall myocardial infarction", "courseInHospital", "Thrombolysed; ventricular fibrillation at 23:30; CPR 20 minutes",
            "causeImmediate", "Ventricular fibrillation", "causeAntecedent", "Acute myocardial infarction", "causeUnderlying", "Coronary artery disease",
            "otherConditions", "Type 2 diabetes", "mannerOfDeath", "NATURAL", "pronouncedBy", "Dr. Deepak Joshi", "bodyHandedTo", "Meena Kolhe (wife)");
        var signed = ok(send("POST", "/api/admissions/" + s.admission() + "/discharge/sign", "dev.doctor", sign("DEATH", body, "2027-09-06T18:20:00Z", 0))).body();
        assertThat(signed.get("deceased").asBoolean()).isTrue();
        assertThat(signed.get("documents").findValuesAsString("kind")).containsExactly("DEATH_SUMMARY", "CAUSE_OF_DEATH");

        // the patient deceased; the bed day charged after the death reversed
        assertThat(app.sql("SELECT deceased_at FROM patient WHERE id = ?::uuid").param(s.patient()).query(java.sql.Timestamp.class).single().toInstant().toString())
            .isEqualTo("2027-09-06T18:20:00Z");
        assertThat(ok(send("GET", "/api/admissions/" + s.admission() + "/running-bill", "bina.billing", null)).body().get("bedDays").asInt()).isEqualTo(1);
        // reminders stop: the future appointment cancelled, the family's link stopped
        assertThat(app.sql("SELECT status || ':' || cancel_reason FROM appointment WHERE patient_id = ?::uuid").param(s.patient()).query(String.class).single())
            .isEqualTo("CANCELLED:The patient died");
        assertThat(ok(send("GET", "/api/admissions/" + s.admission() + "/family-links", "rita.reception", null)).body().get(0).get("active").asBoolean()).isFalse();
        // messages stop: anything for this patient is skipped, whatever it is
        var tx = new TransactionTemplate(txm);
        for (String template : List.of("opd.appointment_cancelled", "bill.receipt")) {
            Map<String, String> params = new HashMap<>();
            for (String p : notificationParams(template)) params.put(p, "x");
            var q = tx.execute(st -> {
                TenantScope.apply(jdbc, TestData.TENANT_A);
                return notifications.send(new NotificationRequest(TestData.TENANT_A, UUID.fromString(s.patient()), "+919807954321", Lang.EN, template, params, null));
            });
            assertThat(q.status()).isEqualTo("skipped_deceased");
        }
        // the cause-of-death sheet is for Form 4 and says it is not the certificate
        String cause = html(s.admission(), "CAUSE_OF_DEATH");
        assertThat(cause).contains("Ventricular fibrillation").contains("Coronary artery disease").contains("Natural").contains("Form 4").contains("not the certificate");
        assertThat(html(s.admission(), "DEATH_SUMMARY")).contains("Death summary").contains("Time of death").contains("Meena Kolhe (wife)");
        // and the deceased patient is not admitted again
        String bed2 = s.bed();
        assertThat(send("POST", "/api/admissions", "rita.reception", Map.of("patientId", s.patient(), "bedId", bed2, "doctorId", doctor, "reason", "Review visit")).raw())
            .contains("patient-deceased");
    }

    /** The parameters a template needs, from the catalogue file. */
    static List<String> notificationParams(String code) throws Exception {
        var root = JsonMapper.builder().build().readTree(DischargesIT.class.getResourceAsStream("/notifications/templates.json"));
        for (var t : root.get("templates")) if (t.get("code").asString().equals(code)) {
            Set<String> out = new LinkedHashSet<>();
            var m = java.util.regex.Pattern.compile("\\{\\{(\\w+)}}").matcher(t.get("text").get("en").asString());
            while (m.find()) out.add(m.group(1));
            return new ArrayList<>(out);
        }
        throw new AssertionError(code);
    }
}
