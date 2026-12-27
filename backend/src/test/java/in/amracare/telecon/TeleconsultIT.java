package in.amracare.telecon;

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
import java.net.http.*;
import java.time.*;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/** DEV-095 done-when: consent, identity check and record of call saved (handbook 9bk, Telemedicine Practice
 *  Guidelines 2020). */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class TeleconsultIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired TestClock.Settable clock;
    @Autowired NumberSeries numbers;
    final HttpClient http = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    static final String A = TestData.FACILITY_A.toString();
    static JdbcClient app;
    final String digits = String.format("98075%05d", new Random().nextInt(100000));
    final Instant now = Instant.now();

    @BeforeEach void setUp() {
        TestData.ensureSeeded();
        for (var s : Map.of("mrn", "TA1", "mrn-temp", "TT1").entrySet()) {
            try { numbers.configure(TestData.TENANT_A, TestData.FACILITY_A, s.getKey(), s.getValue()); }
            catch (UserError e) { if (!e.code().equals("series-exists")) throw e; }
        }
        if (app == null) app = JdbcClient.create(new SingleConnectionDataSource(DatabaseIT.jdbcUrl(), "amracare_app", "amracare", true));
        app.sql("SELECT set_config('app.tenant_id', ?, false)").param(TestData.TENANT_A.toString()).query(String.class).single();
    }
    @AfterEach void tearDown() { clock.reset(); }

    record Res(int status, JsonNode body, String raw) {}
    Res send(String method, String path, String token, Object body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "application/json").header("X-Facility-Id", A)
            .header("Authorization", "Bearer " + token);
        if (!method.equals("GET")) b.header("Idempotency-Key", "k-" + UUID.randomUUID());
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        var r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        boolean isJson = r.headers().firstValue("Content-Type").orElse("").contains("json");
        return new Res(r.statusCode(), isJson && !r.body().isBlank() ? json.readTree(r.body()) : null, r.body());
    }
    Res ok(Res r) { assertThat(r.status()).as(r.raw()).isBetween(200, 204); return r; }

    final String run = UUID.randomUUID().toString().substring(0, 6).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "x");
    /** A staff row for a test user, so the log shows their name; their token is "<user>.<role>". */
    void staff(String user, String name, String doctorId) {
        app.sql("""
                INSERT INTO staff_member (id, tenant_id, user_id, username, full_name, phone, roles, branch_ids, status, doctor_id, created_at, created_by, created_name)
                VALUES (gen_random_uuid(), ?, ?, ?, ?, ?, ARRAY['doctor'], ARRAY[?::uuid], 'ACTIVE', ?::uuid, now(), 't', 'T')""")
            .params(TestData.TENANT_A, user, "tel" + run + "." + user, name, "+9195" + String.format("%08d", Math.abs(user.hashCode()) % 100000000), A, doctorId).update();
    }
    String doctor(String name, String reg) throws Exception {
        var m = new HashMap<String, Object>(Map.of("fullName", name, "specialty", "General Medicine"));
        if (reg != null) m.put("registrationNumber", reg);
        return ok(send("POST", "/api/doctors", "ajay.admin", m)).body().get("id").asString();
    }

    @Test void aTeleconsultationRecordsIdentityConsentAndTheCall() throws Exception {
        String doc = "tdoc" + run, noreg = "treg" + run;
        staff(doc, "Dr. Prachi Wankhade " + run, doctor("Dr. Prachi Wankhade " + run, "MMC 2016/04/1234"));
        staff(noreg, "Dr. No Reg " + run, doctor("Dr. No Reg " + run, null));
        String p = ok(send("POST", "/api/patients", "rita.reception", Map.of("fullName", "Sunanda Mohod", "sex", "FEMALE", "ageYears", 66, "phone", digits, "confirmedNew", true)))
            .body().get("id").asString();
        var base = new HashMap<String, Object>(Map.of("patientId", p, "mode", "VIDEO", "initiatedBy", "DOCTOR", "firstConsult", false, "identity", "NAME_AGE_ADDRESS",
            "identityNote", "Name, age 66 and address Rajapeth given on video; matches record", "consentGiven", true, "consentNote", "Agreed on the call"));

        // only a listed doctor with a registration number; never without consent when the doctor starts it
        assertThat(send("POST", "/api/teleconsults", "rita.reception", base).status()).isEqualTo(403);
        assertThat(send("POST", "/api/teleconsults", "dev.doctor", base).raw()).contains("not-a-listed-doctor");
        assertThat(send("POST", "/api/teleconsults", noreg + ".doctor", base).raw()).contains("doctor-registration-missing");
        var noConsent = new HashMap<>(base); noConsent.put("consentGiven", false);
        assertThat(send("POST", "/api/teleconsults", doc + ".doctor", noConsent).raw()).contains("consent-needed");
        var noNote = new HashMap<>(base); noNote.remove("identityNote");
        assertThat(send("POST", "/api/teleconsults", doc + ".doctor", noNote).raw()).contains("identity-note-needed");
        var caregiver = new HashMap<>(base); caregiver.put("initiatedBy", "CAREGIVER");
        assertThat(send("POST", "/api/teleconsults", doc + ".doctor", caregiver).raw()).contains("caregiver-name-needed");

        // started: the doctor, registration, identity and explicit consent are saved
        var t = ok(send("POST", "/api/teleconsults", doc + ".doctor", base)).body();
        assertThat(t.get("doctorRegistration").asString()).isEqualTo("MMC 2016/04/1234");
        assertThat(t.get("consent").asString()).isEqualTo("EXPLICIT");
        assertThat(t.get("identity").asString()).isEqualTo("NAME_AGE_ADDRESS");
        assertThat(t.get("endedAt").isNull()).isTrue();
        String id = t.get("id").asString();

        // ended with the record of the call, once, by that doctor only
        var end = Map.of("complaint", "Dizzy in the mornings", "findings", "BP 150/90 on home machine; alert, speaking clearly",
            "advice", "Continue amlodipine; check BP twice a day for a week", "outcome", "ADVICE_GIVEN", "followUp", "Video in 1 week");
        assertThat(send("POST", "/api/teleconsults/" + id + "/end", noreg + ".doctor", end).raw()).contains("not-your-teleconsult");
        var done = ok(send("POST", "/api/teleconsults/" + id + "/end", doc + ".doctor", end)).body();
        assertThat(done.get("advice").asString()).isEqualTo("Continue amlodipine; check BP twice a day for a week");
        assertThat(done.get("outcome").asString()).isEqualTo("ADVICE_GIVEN");
        assertThat(done.get("minutes").asInt()).isGreaterThanOrEqualTo(1);
        assertThat(send("POST", "/api/teleconsults/" + id + "/end", doc + ".doctor", end).raw()).contains("teleconsult-ended");
        assertThat(ok(send("GET", "/api/teleconsults", doc + ".doctor", null)).body().findValuesAsString("id")).contains(id);

        // a patient who calls in: consent is implied
        var call = new HashMap<>(base); call.put("initiatedBy", "PATIENT"); call.put("consentGiven", false); call.put("identity", "KNOWN_PATIENT"); call.remove("identityNote");
        assertThat(ok(send("POST", "/api/teleconsults", doc + ".doctor", call)).body().get("consent").asString()).isEqualTo("IMPLIED");

        // saved for good: the record cannot be changed, and opening it is in the patient's access log
        assertThat(catchThrowable(() -> app.sql("UPDATE teleconsult_end SET advice = 'x' WHERE teleconsult_id = ?::uuid").param(id).update())).isNotNull();
        assertThat(catchThrowable(() -> app.sql("DELETE FROM teleconsult WHERE id = ?::uuid").param(id).update())).isNotNull();
        ok(send("GET", "/api/teleconsults/" + id, "nina.nurse", null));
        assertThat(app.sql("SELECT count(*) FROM access_log WHERE patient_id = ?::uuid AND resource = 'teleconsultation'").param(p).query(Long.class).single()).isEqualTo(1);
        assertThat(app.sql("SELECT count(*) FROM audit_event WHERE entity_id = ?::uuid AND action IN ('teleconsult.started', 'teleconsult.ended')").param(id).query(Long.class).single()).isEqualTo(2);
    }
}
