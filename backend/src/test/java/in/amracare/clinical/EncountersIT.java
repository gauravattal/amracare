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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * DEV-030 done-when: EC-21 passes (a note signed the next day shows care time and signing time, and changes after 24
 * hours need a reason); a signed note is immutable (amendments add versions; the database refuses UPDATE and DELETE).
 */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class EncountersIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired TestClock.Settable clock;
    @Autowired NumberSeries numbers;
    final HttpClient http = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    static final LocalDate MON = LocalDate.now(ZoneId.of("Asia/Kolkata"))
        .with(java.time.temporal.TemporalAdjusters.next(DayOfWeek.MONDAY)).plusWeeks(5);
    static final String A = TestData.FACILITY_A.toString();
    static int phone = 0;
    static JdbcClient app;

    @BeforeEach void setUp() {
        TestData.ensureSeeded();
        for (var s : Map.of("mrn", "TA1", "mrn-temp", "TT1").entrySet()) {
            try { numbers.configure(TestData.TENANT_A, TestData.FACILITY_A, s.getKey(), s.getValue()); }
            catch (UserError e) { if (!e.code().equals("series-exists")) throw e; }
        }
        clock.setIst(MON.atTime(10, 5));
        if (app == null) app = JdbcClient.create(new SingleConnectionDataSource(DatabaseIT.jdbcUrl(), "amracare_app", "amracare", true));
        app.sql("SELECT set_config('app.tenant_id', ?, false)").param(TestData.TENANT_A.toString()).query(String.class).single();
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

    String session() throws Exception {
        var d = ok(send("POST", "/api/doctors", "ajay.admin", Map.of("fullName", "Dr. Notes " + UUID.randomUUID().toString().substring(0, 6),
            "specialty", "General Medicine")));
        var r = ok(send("POST", "/api/schedule-rules", "ajay.admin", Map.of("doctorId", d.body().get("id").asString(), "facilityId", A,
            "weekday", 1, "start", "10:00", "end", "13:00", "slotMinutes", 10)));
        return "R:" + r.body().get("id").asString() + ":" + MON;
    }
    String patient(String name) throws Exception {
        return ok(send("POST", "/api/patients", "rita.reception", Map.of("fullName", name, "sex", "MALE", "ageYears", 40,
            "phone", "98020" + String.format("%05d", ++phone), "confirmedNew", true))).body().get("id").asString();
    }
    String token(String key, String patient) throws Exception {
        return ok(send("POST", "/api/queue/tokens", "rita.reception", Map.of("sessionKey", key, "patientId", patient))).body().get("id").asString();
    }
    static Map<String, Object> note(Map<String, String> text, boolean sign, String reason, int base) {
        var m = new HashMap<String, Object>(Map.of("text", text, "sign", sign, "baseVersion", base));
        if (reason != null) m.put("reason", reason);
        return m;
    }
    Res save(String id, String who, Map<String, Object> body) throws Exception { return send("POST", "/api/encounters/" + id + "/note", who, body); }

    @Test void aSignedNoteNeverChangesAndAmendmentsAreNewVersions() throws Exception {
        String key = session(), p = patient("Mahesh Notes"), t = token(key, p);

        assertThat(send("POST", "/api/encounters", "nina.nurse", Map.of("tokenId", t)).status()).isEqualTo(403);
        var enc = ok(send("POST", "/api/encounters", "dev.doctor", Map.of("tokenId", t))).body();
        String id = enc.get("id").asString();
        assertThat(enc.get("state").asString()).isEqualTo("EMPTY");
        assertThat(enc.get("careStartedAt").asString()).isEqualTo(MON.atTime(10, 5).atZone(ZoneId.of("Asia/Kolkata")).toInstant().toString());
        clock.advance(Duration.ofMinutes(3));
        assertThat(ok(send("POST", "/api/encounters", "dev.doctor", Map.of("tokenId", t))).body().get("id").asString())
            .as("starting again returns the same visit, with the first care time").isEqualTo(id);

        assertThat(save(id, "dev.doctor", note(Map.of("diagnosis", "  "), false, null, 0)).raw()).contains("note-empty");
        var v1 = ok(save(id, "dev.doctor", note(Map.of("chiefComplaint", "Fever 3 days", "diagnosis", "Viral fever"), false, null, 0))).body();
        assertThat(v1.get("state").asString()).isEqualTo("DRAFT");
        assertThat(v1.get("current").get("writtenByName").asString()).isEqualTo("Test dev");
        assertThat(save(id, "dev.doctor", note(Map.of("diagnosis", "x"), false, null, 0)).raw()).as("stale screen").contains("note-changed");
        assertThat(save(id, "nina.nurse", note(Map.of("diagnosis", "x"), true, null, 1)).status()).isEqualTo(403);

        var v2 = ok(save(id, "dev.doctor", note(Map.of("chiefComplaint", "Fever 3 days", "diagnosis", "Viral fever", "plan", "Paracetamol, fluids"), true, null, 1))).body();
        assertThat(v2.get("state").asString()).isEqualTo("SIGNED");
        assertThat(v2.get("signed").get("version").asInt()).isEqualTo(2);
        assertThat(v2.get("reasonNeeded").asBoolean()).isTrue();

        // after signing: no drafts, no silent edits; an amendment needs a reason and is a new signed version
        assertThat(save(id, "dev.doctor", note(Map.of("diagnosis", "Dengue?"), false, "lab", 2)).raw()).contains("amend-must-sign");
        assertThat(save(id, "dev.doctor", note(Map.of("diagnosis", "Dengue fever"), true, null, 2)).raw()).contains("reason-required");
        assertThat(save(id, "dev.doctor", note(Map.of("chiefComplaint", "Fever 3 days", "diagnosis", "Viral fever", "plan", "Paracetamol, fluids"), true, "same", 2)).raw())
            .contains("note-unchanged");
        var v3 = ok(save(id, "dev.doctor", note(Map.of("chiefComplaint", "Fever 3 days", "diagnosis", "Dengue fever", "plan", "NS1 positive; fluids"), true, "NS1 report came positive", 2))).body();
        assertThat(v3.get("state").asString()).isEqualTo("AMENDED");
        assertThat(v3.get("versions").size()).isEqualTo(3);
        assertThat(v3.get("versions").get(1).get("text").get("diagnosis").asString()).as("the first signed text is kept").isEqualTo("Viral fever");
        assertThat(v3.get("current").get("reason").asString()).isEqualTo("NS1 report came positive");

        // a nurse may read the note; reception may not
        assertThat(ok(send("GET", "/api/encounters/" + id, "nina.nurse", null)).body().get("signed").get("version").asInt()).isEqualTo(3);
        assertThat(send("GET", "/api/encounters/" + id, "rita.reception", null).status()).isEqualTo(403);
        assertThat(ok(send("GET", "/api/encounters/by-token/" + t, "dev.doctor", null)).body().get("id").asString()).isEqualTo(id);
        var triage = ok(send("GET", "/api/triage?sessionKey=" + URLEncoder.encode(key, StandardCharsets.UTF_8), "dev.doctor", null)).body();
        assertThat(triage.get("lines").get(0).get("noteState").asString()).isEqualTo("AMENDED");

        // immutable by construction: the app's database role cannot change or delete a version
        assertThatThrownBy(() -> app.sql("UPDATE clinical_note_version SET diagnosis = 'tampered' WHERE encounter_id = ?::uuid").param(id).update())
            .rootCause().hasMessageContaining("permission denied");
        assertThatThrownBy(() -> app.sql("DELETE FROM clinical_note_version WHERE encounter_id = ?::uuid").param(id).update())
            .rootCause().hasMessageContaining("permission denied");
        assertThatThrownBy(() -> app.sql("UPDATE encounter SET care_started_at = now() WHERE id = ?::uuid").param(id).update())
            .rootCause().hasMessageContaining("permission denied");
        assertThat(app.sql("SELECT string_agg(action, ',' ORDER BY occurred_at) FROM audit_event WHERE entity_id = ?::uuid").param(id)
            .query(String.class).single()).isEqualTo("encounter.started,note.saved,note.signed,note.amended");
    }

    @Test void ec21ANoteSignedTheNextDayShowsBothTimesAndNeedsAReason() throws Exception {
        String key = session(), p = patient("Late Notes"), t = token(key, p);
        String id = ok(send("POST", "/api/encounters", "dev.doctor", Map.of("tokenId", t))).body().get("id").asString();
        ok(save(id, "dev.doctor", note(Map.of("examination", "Chest clear"), false, null, 0)));
        assertThat(ok(send("GET", "/api/encounters/unsigned", "dev.doctor", null)).body().findValuesAsString("id")).contains(id);

        clock.advance(Duration.ofHours(23));          // next morning, still within 24 hours: no reason needed
        var fine = ok(send("GET", "/api/encounters/" + id, "dev.doctor", null)).body();
        assertThat(fine.get("reasonNeeded").asBoolean()).isFalse();
        clock.advance(Duration.ofHours(2));           // 25 hours after care
        assertThat(ok(send("GET", "/api/encounters/" + id, "dev.doctor", null)).body().get("reasonNeeded").asBoolean()).isTrue();
        assertThat(save(id, "dev.doctor", note(Map.of("examination", "Chest clear", "diagnosis", "URTI"), true, null, 1)).raw()).contains("reason-required");
        var signed = ok(save(id, "dev.doctor", note(Map.of("examination", "Chest clear", "diagnosis", "URTI"), true, "Emergency duty yesterday", 1))).body();

        Instant care = Instant.parse(signed.get("careStartedAt").asString());
        Instant signedAt = Instant.parse(signed.get("signed").get("writtenAt").asString());
        assertThat(Duration.between(care, signedAt)).isEqualTo(Duration.ofHours(25));
        assertThat(signed.get("signed").get("reason").asString()).isEqualTo("Emergency duty yesterday");

        var visits = ok(send("GET", "/api/patients/" + p + "/encounters", "dev.doctor", null)).body();
        assertThat(visits.size()).isEqualTo(1);
        assertThat(visits.get(0).get("diagnosis").asString()).isEqualTo("URTI");
        assertThat(Instant.parse(visits.get(0).get("careStartedAt").asString())).isEqualTo(care);
        assertThat(Instant.parse(visits.get(0).get("signedAt").asString())).isEqualTo(signedAt);
        assertThat(ok(send("GET", "/api/encounters/unsigned", "dev.doctor", null)).body().findValuesAsString("id")).doesNotContain(id);
        assertThat(send("GET", "/api/encounters/unsigned", "nina.nurse", null).status()).isEqualTo(403);
    }
}
