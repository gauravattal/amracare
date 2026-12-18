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

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DEV-029 done-when: the nurse records vitals at triage; out-of-range values are flagged on the doctor's screen.
 * Real HTTP and database; the clock is set by the test.
 */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class VitalsIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired TestClock.Settable clock;
    @Autowired NumberSeries numbers;
    final HttpClient http = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    static final LocalDate MON = LocalDate.now(ZoneId.of("Asia/Kolkata"))
        .with(java.time.temporal.TemporalAdjusters.next(DayOfWeek.MONDAY)).plusWeeks(3);
    static final String A = TestData.FACILITY_A.toString();
    static int phone = 0;

    @BeforeEach void setUp() {
        TestData.ensureSeeded();
        for (var s : Map.of("mrn", "TA1", "mrn-temp", "TT1").entrySet()) {
            try { numbers.configure(TestData.TENANT_A, TestData.FACILITY_A, s.getKey(), s.getValue()); }
            catch (UserError e) { if (!e.code().equals("series-exists")) throw e; }
        }
        clock.setIst(MON.atTime(9, 30));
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
    Res vitals(String token, Map<String, Object> body) throws Exception { return send("POST", "/api/vitals", token, body); }

    String session() throws Exception {
        var d = ok(send("POST", "/api/doctors", "ajay.admin", Map.of("fullName", "Dr. Vitals " + UUID.randomUUID().toString().substring(0, 6),
            "specialty", "General Medicine")));
        var r = ok(send("POST", "/api/schedule-rules", "ajay.admin", Map.of("doctorId", d.body().get("id").asString(), "facilityId", A,
            "weekday", 1, "start", "10:00", "end", "13:00", "slotMinutes", 10)));
        return "R:" + r.body().get("id").asString() + ":" + MON;
    }
    String patient(String name) throws Exception {
        return ok(send("POST", "/api/patients", "rita.reception", Map.of("fullName", name, "sex", "FEMALE", "ageYears", 52,
            "phone", "98010" + String.format("%05d", ++phone), "confirmedNew", true))).body().get("id").asString();
    }
    String token(String key, String patient) throws Exception {
        return ok(send("POST", "/api/queue/tokens", "rita.reception", Map.of("sessionKey", key, "patientId", patient))).body().get("id").asString();
    }
    JsonNode triage(String key, String who) throws Exception {
        return ok(send("GET", "/api/triage?sessionKey=" + URLEncoder.encode(key, StandardCharsets.UTF_8), who, null)).body();
    }
    static String level(JsonNode reading, String measure) {
        for (var f : reading.get("assessment")) if (f.get("measure").asString().equals(measure)) return f.get("level").asString();
        return null;
    }

    @Test void theNurseRecordsAndTheDoctorSeesTheFlags() throws Exception {
        String key = session();
        String sunita = patient("Sunita Vitals"), ravi = patient("Ravi Vitals");
        String t1 = token(key, sunita), t2 = token(key, ravi);

        var r = ok(vitals("nina.nurse", Map.of("patientId", sunita, "tokenId", t1, "temperatureC", 38.9, "pulse", 118,
            "systolic", 164, "diastolic", 98, "spo2", 91, "weightKg", 72.5, "heightCm", 158, "note", "Cough for 5 days"))).body();
        assertThat(level(r, "TEMPERATURE")).isEqualTo("HIGH");
        assertThat(level(r, "SPO2")).isEqualTo("LOW");
        assertThat(level(r, "BMI")).isEqualTo("HIGH");
        assertThat(r.get("bmi").decimalValue()).isEqualByComparingTo("29.0");
        assertThat(r.get("worstLevel").asString()).isEqualTo("HIGH");
        assertThat(r.get("ageMonths").asInt()).isBetween(52 * 12, 54 * 12);
        assertThat(r.get("ageEstimated").asBoolean()).isTrue();
        ok(vitals("dev.doctor", Map.of("patientId", ravi, "tokenId", t2, "spo2", 86)));     // a doctor may take vitals too

        // the doctor's screen: each token with its visit's newest reading
        var view = triage(key, "dev.doctor");
        assertThat(view.get("queueVersion").asInt()).isPositive();
        JsonNode first = view.get("lines").get(0), second = view.get("lines").get(1);
        assertThat(first.get("patientName").asString()).isEqualTo("Sunita Vitals");
        assertThat(first.get("sex").asString()).isEqualTo("FEMALE");
        assertThat(first.get("ageYears").asInt()).isBetween(52, 53);   // registered today by age, read weeks later
        assertThat(first.get("latest").get("worstLevel").asString()).isEqualTo("HIGH");
        assertThat(second.get("latest").get("worstLevel").asString()).isEqualTo("CRITICAL_LOW");
        assertThat(triage(key, "nina.nurse").get("lines").size()).isEqualTo(2);

        // permissions: reception and pharmacy neither record nor read vitals
        assertThat(vitals("rita.reception", Map.of("patientId", sunita, "pulse", 80)).status()).isEqualTo(403);
        assertThat(send("GET", "/api/triage?sessionKey=" + URLEncoder.encode(key, StandardCharsets.UTF_8), "rita.reception", null).status()).isEqualTo(403);
        assertThat(send("GET", "/api/patients/" + sunita + "/vitals", "pat.pharmacist", null).status()).isEqualTo(403);

        // entered in error: hidden from the screen, kept in the history with the reason
        String id = r.get("id").asString();
        assertThat(send("POST", "/api/vitals/" + id + "/void", "nina.nurse", Map.of("reason", " ")).status()).isEqualTo(400);
        var voided = ok(send("POST", "/api/vitals/" + id + "/void", "nina.nurse", Map.of("reason", "Wrong patient's thermometer"))).body();
        assertThat(voided.get("voidReason").asString()).isEqualTo("Wrong patient's thermometer");
        assertThat(send("POST", "/api/vitals/" + id + "/void", "nina.nurse", Map.of("reason", "again")).raw()).contains("already-voided");
        assertThat(triage(key, "dev.doctor").get("lines").get(0).get("latest").isNull()).isTrue();
        clock.advance(Duration.ofMinutes(2));
        ok(vitals("nina.nurse", Map.of("patientId", sunita, "tokenId", t1, "temperatureC", 37.1)));
        assertThat(triage(key, "dev.doctor").get("lines").get(0).get("latest").get("worstLevel").asString()).isEqualTo("NORMAL");
        var history = ok(send("GET", "/api/patients/" + sunita + "/vitals", "dev.doctor", null)).body();
        assertThat(history.size()).isEqualTo(2);
        assertThat(history.get(0).get("temperatureC").decimalValue()).isEqualByComparingTo("37.1");
        assertThat(history.get(1).get("voidedAt").isNull()).isFalse();

        // what was flagged is stored with the reading, and every step is audited
        var app = JdbcClient.create(new SingleConnectionDataSource(DatabaseIT.jdbcUrl(), "amracare_app", "amracare", true));
        app.sql("SELECT set_config('app.tenant_id', ?, false)").param(TestData.TENANT_A.toString()).query(String.class).single();
        assertThat(app.sql("SELECT assessment::text FROM vitals WHERE id = ?::uuid").param(id).query(String.class).single()).contains("SPO2");
        assertThat(app.sql("SELECT count(*) FROM audit_event WHERE action IN ('vitals.recorded','vitals.voided') AND details->>'patient' = ?")
            .param(sunita).query(Integer.class).single()).isEqualTo(3);
    }

    @Test void impossibleOrIncompleteValuesAreRefused() throws Exception {
        String key = session();
        String p = patient("Check Vitals"), other = patient("Other Vitals");
        String t = token(key, p);
        assertThat(vitals("nina.nurse", Map.of("patientId", p)).raw()).contains("vitals-empty");
        assertThat(vitals("nina.nurse", Map.of("patientId", p, "systolic", 120)).raw()).contains("bp-incomplete");
        assertThat(vitals("nina.nurse", Map.of("patientId", p, "systolic", 80, "diastolic", 90)).raw()).contains("bp-order");
        assertThat(vitals("nina.nurse", Map.of("patientId", p, "temperatureC", 98.6)).status()).as("°F sent as °C").isEqualTo(400);
        assertThat(vitals("nina.nurse", Map.of("patientId", p, "spo2", 101)).status()).isEqualTo(400);
        assertThat(vitals("nina.nurse", Map.of("patientId", other, "tokenId", t, "pulse", 80)).raw()).contains("token-patient-mismatch");
        var noToken = ok(vitals("nina.nurse", Map.of("patientId", p, "pulse", 80))).body();   // without a visit: still recorded
        assertThat(noToken.get("tokenId").isNull()).isTrue();
        assertThat(triage(key, "nina.nurse").get("lines").get(0).get("latest").get("pulse").asInt())
            .as("a reading taken today without the token still shows for the visit").isEqualTo(80);
    }
}
