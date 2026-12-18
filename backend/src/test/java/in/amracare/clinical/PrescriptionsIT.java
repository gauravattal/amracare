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
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * DEV-031 done-when: EC-17 to EC-20 pass. Real HTTP and database, the starter medicine list, the clock set by the test.
 */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class, PrescriptionsIT.Events.class})
class PrescriptionsIT extends DatabaseIT {
    @TestConfiguration
    static class Events {
        static final List<PrescriptionSigned> SIGNED = new CopyOnWriteArrayList<>();
        @Bean Object prescriptionSignedRecorder() {
            return new Object() { @EventListener void on(PrescriptionSigned e) { SIGNED.add(e); } };
        }
    }

    @LocalServerPort int port;
    @org.springframework.test.context.bean.override.mockito.MockitoBean(reset = org.springframework.test.context.bean.override.mockito.MockReset.NONE)
    in.amracare.documents.Documents documents;   // DEV-032: no Gotenberg here; not reset, as the PDF step runs after each test method
    @Autowired TestClock.Settable clock;
    @Autowired NumberSeries numbers;
    final HttpClient http = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    static final LocalDate MON = LocalDate.now(ZoneId.of("Asia/Kolkata"))
        .with(java.time.temporal.TemporalAdjusters.next(DayOfWeek.MONDAY)).plusWeeks(7);
    static final String A = TestData.FACILITY_A.toString();
    static int phone = 0;
    static JdbcClient app;

    @BeforeEach void setUp() throws Exception {
        TestData.ensureSeeded();
        for (var s : Map.of("mrn", "TA1", "mrn-temp", "TT1").entrySet()) {
            try { numbers.configure(TestData.TENANT_A, TestData.FACILITY_A, s.getKey(), s.getValue()); }
            catch (UserError e) { if (!e.code().equals("series-exists")) throw e; }
        }
        clock.setIst(MON.atTime(10, 5));
        if (app == null) app = JdbcClient.create(new SingleConnectionDataSource(DatabaseIT.jdbcUrl(), "amracare_app", "amracare", true));
        app.sql("SELECT set_config('app.tenant_id', ?, false)").param(TestData.TENANT_A.toString()).query(String.class).single();
        org.mockito.Mockito.when(documents.prescription(org.mockito.ArgumentMatchers.any(in.amracare.documents.RxSheet.class),
                org.mockito.ArgumentMatchers.any(in.amracare.shared.Lang.class)))
            .thenAnswer(i -> new in.amracare.documents.RenderedDocument("%PDF-stand-in".getBytes(), "prescription", 2,
                ((in.amracare.shared.Lang) i.getArgument(1)).code(), "b".repeat(64)));
        var r = ok(send("POST", "/api/drugs/starter", "ajay.admin", null)).body();
        assertThat(r.get("added").asInt() + r.get("alreadyThere").asInt()).isEqualTo(41);
    }
    @AfterEach void tearDown() { clock.reset(); }

    record Res(int status, JsonNode body, String raw) {}
    Res send(String method, String path, String token, Object body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Authorization", "Bearer " + token).header("Content-Type", "application/json").header("X-Facility-Id", A);
        if (!method.equals("GET")) b.header("Idempotency-Key", "k-" + UUID.randomUUID());
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        var r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        return new Res(r.statusCode(), r.body().isBlank() ? null : json.readTree(r.body()), r.body());
    }
    Res ok(Res r) { assertThat(r.status()).as(r.raw()).isBetween(200, 201); return r; }

    LocalDate day() { return LocalDate.ofInstant(clock.instant(), ZoneId.of("Asia/Kolkata")); }

    /** A session today (by the test clock) for a new doctor, 10:00–13:00. */
    String session() throws Exception {
        var d = ok(send("POST", "/api/doctors", "ajay.admin", Map.of("fullName", "Dr. Rx " + UUID.randomUUID().toString().substring(0, 6),
            "specialty", "General Medicine")));
        var r = ok(send("POST", "/api/schedule-rules", "ajay.admin", Map.of("doctorId", d.body().get("id").asString(), "facilityId", A,
            "weekday", day().getDayOfWeek().getValue(), "start", "10:00", "end", "13:00", "slotMinutes", 10,
            "validFrom", day().toString())));
        return "R:" + r.body().get("id").asString() + ":" + day();
    }
    String patient(String name, int ageYears, List<String> allergies) throws Exception {
        return ok(send("POST", "/api/patients", "rita.reception", Map.of("fullName", name, "sex", "FEMALE", "ageYears", ageYears,
            "phone", "98030" + String.format("%05d", ++phone), "confirmedNew", true, "allergies", allergies))).body().get("id").asString();
    }
    /** A token in a new session and the visit started by the doctor. */
    String visit(String patient, String doctor) throws Exception {
        String t = ok(send("POST", "/api/queue/tokens", "rita.reception", Map.of("sessionKey", session(), "patientId", patient))).body().get("id").asString();
        return ok(send("POST", "/api/encounters", doctor, Map.of("tokenId", t))).body().get("id").asString();
    }
    String drug(String label) throws Exception {
        var found = ok(send("GET", "/api/drugs?limit=50&q=" + URLEncoder.encode(label.split(" ")[0], StandardCharsets.UTF_8), "dev.doctor", null)).body();
        for (var d : found) if (d.get("label").asString().equals(label)) return d.get("id").asString();
        throw new AssertionError("no " + label + " in " + found);
    }
    static Map<String, Object> item(String drugId, String dose, String freq, Integer days, String override) {
        var m = new HashMap<String, Object>(Map.of("drugId", drugId, "dose", dose, "frequency", freq, "timing", "AFTER_FOOD"));
        if (days != null) m.put("durationDays", days);
        if (override != null) m.put("overrideReason", override);
        return m;
    }
    static Map<String, Object> rx(List<Map<String, Object>> items, boolean sign, String reason, int base) {
        var m = new HashMap<String, Object>(Map.of("items", items, "sign", sign, "baseVersion", base));
        if (reason != null) m.put("reason", reason);
        return m;
    }
    Res save(String enc, String who, Map<String, Object> body) throws Exception { return send("POST", "/api/encounters/" + enc + "/prescription", who, body); }
    JsonNode check(String enc, List<Map<String, Object>> items) throws Exception {
        return ok(send("POST", "/api/encounters/" + enc + "/prescription/check", "dev.doctor", Map.of("items", items))).body();
    }
    static List<String> codes(JsonNode line) {
        List<String> out = new ArrayList<>();
        line.get("issues").forEach(i -> out.add(i.get("code").asString()));
        return out;
    }

    @Test void ec17AnAllergyToTheDrugsClassStopsSigningUntilAReasonIsGiven() throws Exception {
        String p = patient("Kavita Allergy", 35, List.of("Penicillin"));
        String enc = visit(p, "dev.doctor");
        String amox = drug("Amoxicillin 500 mg capsule"), pcm = drug("Paracetamol 650 mg tablet");
        var c = check(enc, List.of(item(amox, "1", "TDS", 5, null), item(pcm, "1", "SOS", 3, null)));
        var line = c.get("lines").get(0);
        assertThat(codes(line)).containsExactly("ALLERGY_CLASS");
        assertThat(line.get("issues").get(0).get("severity").asString()).isEqualTo("STOP");
        assertThat(line.get("issues").get(0).get("subject").asString()).isEqualTo("Penicillin");
        assertThat(line.get("needsOverride").asBoolean()).isTrue();
        assertThat(c.get("lines").get(1).get("issues").size()).isZero();

        assertThat(save(enc, "dev.doctor", rx(List.of(item(amox, "1", "TDS", 5, null)), true, null, 0)).raw()).contains("override-required");
        var draft = ok(save(enc, "dev.doctor", rx(List.of(item(amox, "1", "TDS", 5, null)), false, null, 0))).body();
        assertThat(draft.get("state").asString()).as("a draft may keep a stop").isEqualTo("DRAFT");
        var signed = ok(save(enc, "dev.doctor", rx(List.of(item(amox, "1", "TDS", 5, "Took amoxicillin in 2025 without reaction"),
            item(pcm, "1", "SOS", 3, "ignored: no stop")), true, null, 1))).body();
        assertThat(signed.get("state").asString()).isEqualTo("SIGNED");
        var items = signed.get("signed").get("items");
        assertThat(items.get(0).get("overrideReason").asString()).isEqualTo("Took amoxicillin in 2025 without reaction");
        assertThat(codes(items.get(0))).containsExactly("ALLERGY_CLASS");
        assertThat(items.get(1).get("overrideReason").isNull()).isTrue();
        assertThat(items.get(1).get("route").asString()).isEqualTo("ORAL");
        assertThat(app.sql("SELECT details->>'overrides' FROM audit_event WHERE action = 'prescription.signed' AND entity_id = ?::uuid")
            .param(signed.get("id").asString()).query(String.class).single()).contains("ALLERGY_CLASS").contains("2025 without reaction");

        // who may: a nurse reads but cannot prescribe; the pharmacist reads; reception neither reads nor finds medicines
        assertThat(save(enc, "nina.nurse", rx(List.of(item(pcm, "1", "OD", 1, null)), false, null, 2)).status()).isEqualTo(403);
        assertThat(ok(send("GET", "/api/encounters/" + enc + "/prescription", "nina.nurse", null)).body().get("state").asString()).isEqualTo("SIGNED");
        assertThat(ok(send("GET", "/api/encounters/" + enc + "/prescription", "pat.pharmacist", null)).body().get("current").get("version").asInt()).isEqualTo(2);
        assertThat(send("GET", "/api/encounters/" + enc + "/prescription", "rita.reception", null).status()).isEqualTo(403);
        assertThat(send("GET", "/api/drugs?q=para", "rita.reception", null).status()).isEqualTo(403);
    }

    @Test void ec18AChildsDoseIsCheckedByWeightAndAMissingWeightIsFlagged() throws Exception {
        String p = patient("Aarav Child", 3, List.of());
        String enc = visit(p, "dev.doctor");
        String syrup = drug("Amoxicillin 250 mg/5 ml syrup");
        var noWeight = check(enc, List.of(item(syrup, "5", "TDS", 5, null)));
        assertThat(codes(noWeight.get("lines").get(0))).containsExactly("WEIGHT_MISSING");
        assertThat(noWeight.get("weightKg").isNull()).isTrue();
        assertThat(noWeight.get("ageMonths").asInt()).as("registered as 3 years old: an estimated birth date").isBetween(36, 50);

        ok(send("POST", "/api/vitals", "nina.nurse", Map.of("patientId", p, "weightKg", 12)));
        var high = check(enc, List.of(item(syrup, "10", "TDS", 5, null))).get("lines").get(0);
        assertThat(codes(high)).containsExactly("DOSE_ABOVE_RANGE");
        assertThat(high.get("issues").get(0).get("dailyMg").decimalValue()).isEqualByComparingTo("1500");
        assertThat(high.get("issues").get(0).get("limitMg").decimalValue()).isEqualByComparingTo("1080");
        assertThat(codes(check(enc, List.of(item(syrup, "1", "BD", 5, null))).get("lines").get(0))).containsExactly("DOSE_BELOW_RANGE");
        var right = check(enc, List.of(item(syrup, "5", "TDS", 5, null)));
        assertThat(right.get("weightKg").decimalValue()).isEqualByComparingTo("12");
        assertThat(right.get("lines").get(0).get("issues").size()).isZero();
        var signed = ok(save(enc, "dev.doctor", rx(List.of(item(syrup, "5", "TDS", 5, null)), true, null, 0))).body();
        assertThat(signed.get("signed").get("weightKg").decimalValue()).as("the weight used is kept").isEqualByComparingTo("12");

        clock.advance(Duration.ofDays(31));          // a month later the weight is too old for a child
        String later = visit(p, "dev.doctor");
        assertThat(codes(check(later, List.of(item(syrup, "5", "TDS", 5, null))).get("lines").get(0))).contains("WEIGHT_MISSING");
    }

    @Test void ec19ASignedPrescriptionIsLockedAndAChangeIsANewVersionThatAlertsThePharmacy() throws Exception {
        String p = patient("Lock Rx", 45, List.of());
        String enc = visit(p, "dev.doctor");
        String pcm = drug("Paracetamol 650 mg tablet"), pan = drug("Pantoprazole 40 mg tablet");
        int before = Events.SIGNED.size();
        var v1 = ok(save(enc, "dev.doctor", rx(List.of(item(pcm, "1", "TDS", 3, null)), true, null, 0))).body();
        assertThat(save(enc, "dev.doctor", rx(List.of(item(pcm, "1", "BD", 3, null)), false, "x", 1)).raw()).contains("amend-must-sign");
        assertThat(save(enc, "dev.doctor", rx(List.of(item(pcm, "1", "BD", 3, null)), true, null, 1)).raw()).contains("reason-required");
        assertThat(save(enc, "dev.doctor", rx(List.of(item(pcm, "1", "TDS", 3, null)), true, "same", 1)).raw()).contains("prescription-unchanged");
        assertThat(save(enc, "dev.doctor", rx(List.of(item(pcm, "1", "BD", 3, null)), true, "stale", 0)).raw()).contains("prescription-changed");
        var v2 = ok(save(enc, "dev.doctor", rx(List.of(item(pcm, "1", "BD", 3, null), item(pan, "1", "OD", 5, null)), true, "Acidity added", 1))).body();
        assertThat(v2.get("state").asString()).isEqualTo("REVISED");
        assertThat(v2.get("versions").size()).isEqualTo(2);
        assertThat(v2.get("versions").get(1).get("items").get(0).get("frequency").asString()).as("version 1 unchanged").isEqualTo("TDS");
        assertThat(v2.get("signed").get("reason").asString()).isEqualTo("Acidity added");

        var mine = Events.SIGNED.subList(before, Events.SIGNED.size()).stream().filter(e -> e.prescriptionId().toString().equals(v1.get("id").asString())).toList();
        assertThat(mine).extracting(PrescriptionSigned::version, PrescriptionSigned::revision).containsExactly(
            org.assertj.core.groups.Tuple.tuple(1, false), org.assertj.core.groups.Tuple.tuple(2, true));

        String id = v1.get("id").asString();
        for (String sql : List.of("UPDATE prescription_item SET dose = 9", "DELETE FROM prescription_item", "UPDATE prescription_version SET status = 'DRAFT'",
                "DELETE FROM prescription_version", "UPDATE prescription SET patient_id = patient_id", "DELETE FROM prescription WHERE id = '" + id + "'"))
            assertThatThrownBy(() -> app.sql(sql).update()).as(sql).rootCause().hasMessageContaining("permission denied");
        assertThat(app.sql("SELECT string_agg(action, ',' ORDER BY occurred_at) FROM audit_event WHERE entity_id = ?::uuid").param(id)
            .query(String.class).single()).isEqualTo("prescription.signed,prescription.revised");
    }

    @Test void ec20TheSameIngredientFromAnotherDoctorWhileStillBeingTakenIsFlagged() throws Exception {
        String p = patient("Dup Rx", 50, List.of());
        String first = visit(p, "dev.doctor");
        String dolo = drug("Paracetamol 650 mg tablet"), pcm500 = drug("Paracetamol 500 mg tablet"), cet = drug("Cetirizine 10 mg tablet");
        ok(save(first, "dev.doctor", rx(List.of(item(dolo, "1", "TDS", 5, null)), true, null, 0)));

        clock.advance(Duration.ofDays(2));
        String second = visit(p, "two-dev.doctor");
        var c = ok(send("POST", "/api/encounters/" + second + "/prescription/check", "two-dev.doctor",
            Map.of("items", List.of(item(pcm500, "1", "SOS", 3, null), item(cet, "1", "HS", 5, null), item(dolo, "1", "OD", 2, null))))).body();
        var dup = c.get("lines").get(0).get("issues").get(0);
        assertThat(dup.get("code").asString()).isEqualTo("DUPLICATE_ACTIVE");
        assertThat(dup.get("severity").asString()).isEqualTo("WARN");
        assertThat(dup.get("subject").asString()).isEqualTo("Paracetamol 650 mg tablet");
        assertThat(dup.get("otherDoctor").asString()).isEqualTo("Test dev");
        assertThat(c.get("lines").get(1).get("issues").size()).isZero();
        assertThat(codes(c.get("lines").get(2))).containsExactly("DUPLICATE_IN_PRESCRIPTION", "DUPLICATE_ACTIVE");
        assertThat(ok(save(second, "two-dev.doctor", rx(List.of(item(pcm500, "1", "SOS", 3, null)), true, null, 0))).body()
            .get("state").asString()).as("warnings do not block signing").isEqualTo("SIGNED");

        clock.advance(Duration.ofDays(4));          // the 5-day course started 6 days ago has ended
        String third = visit(p, "dev.doctor");
        var later = check(third, List.of(item(dolo, "1", "TDS", 3, null))).get("lines").get(0);
        assertThat(codes(later)).as("only the SOS paracetamol of 4 days ago (3 days) has ended too").isEmpty();
    }

    @Test void theMedicineListIsKeptByThePharmacistAndAdminsAndNothingIsDeleted() throws Exception {
        var body = new HashMap<String, Object>(Map.of("genericName", "Ranitidine", "brandName", "Rantac " + UUID.randomUUID().toString().substring(0, 4),
            "form", "TABLET", "strength", "150 mg", "doseUnit", "TABLET", "mgPerUnit", 150, "classes", List.of("H2 Blocker"), "adultMaxMgDay", 300));
        assertThat(send("POST", "/api/drugs", "dev.doctor", body).status()).isEqualTo(403);
        var d = ok(send("POST", "/api/drugs", "pat.pharmacist", body)).body();
        assertThat(d.get("ingredients").get(0).asString()).isEqualTo("ranitidine");
        assertThat(d.get("classes").get(0).asString()).isEqualTo("h2 blocker");
        assertThat(d.get("label").asString()).startsWith("Ranitidine (Rantac").endsWith("150 mg tablet");
        assertThat(send("POST", "/api/drugs", "pat.pharmacist", body).raw()).contains("drug-exists");
        var half = new HashMap<>(body);
        half.put("strength", "300 mg");
        half.put("childMgPerKgDayMin", 2);
        assertThat(send("POST", "/api/drugs", "pat.pharmacist", half).raw()).contains("child-range-incomplete");

        String id = d.get("id").asString();
        var off = new HashMap<>(body);
        off.put("active", false);
        off.put("version", 9);
        assertThat(send("PUT", "/api/drugs/" + id, "ajay.admin", off).raw()).contains("drug-changed");
        off.put("version", 1);
        assertThat(ok(send("PUT", "/api/drugs/" + id, "ajay.admin", off)).body().get("active").asBoolean()).isFalse();
        assertThat(ok(send("GET", "/api/drugs?q=ranitidine", "dev.doctor", null)).body().findValuesAsString("id")).doesNotContain(id);
        assertThat(ok(send("GET", "/api/drugs?includeInactive=true&q=ranitidine", "dev.doctor", null)).body().findValuesAsString("id")).contains(id);
        String enc = visit(patient("Off List", 30, List.of()), "dev.doctor");
        assertThat(save(enc, "dev.doctor", rx(List.of(item(id, "1", "BD", 5, null)), false, null, 0)).raw()).contains("drug-inactive");
        assertThatThrownBy(() -> app.sql("DELETE FROM drug WHERE id = ?::uuid").param(id).update()).rootCause().hasMessageContaining("permission denied");
        var second = ok(send("POST", "/api/drugs/starter", "ajay.admin", null)).body();
        assertThat(second.get("added").asInt()).as("the starter list is added once").isZero();
    }
}
