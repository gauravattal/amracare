package in.amracare.homelog;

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

/** DEV-092 done-when: the doctor sees the trend in the consult screen (handbook 9bi): home BP and sugar logged in the
 *  app, checked on entry, removable, and summed up for the doctor over 7 and 30 days. */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class HomeLogIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired TestClock.Settable clock;
    @Autowired NumberSeries numbers;
    final HttpClient http = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    static final String A = TestData.FACILITY_A.toString();
    static JdbcClient app;
    final String digits = String.format("98074%05d", new Random().nextInt(100000));
    final Instant now = LocalDateTime.of(2029, 6, 15, 9, 0).atZone(ZoneId.of("Asia/Kolkata")).toInstant();

    @BeforeEach void setUp() {
        TestData.ensureSeeded();
        for (var s : Map.of("mrn", "TA1", "mrn-temp", "TT1").entrySet()) {
            try { numbers.configure(TestData.TENANT_A, TestData.FACILITY_A, s.getKey(), s.getValue()); }
            catch (UserError e) { if (!e.code().equals("series-exists")) throw e; }
        }
        clock.set(now);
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
    Map<String, Object> bp(int s, int d, int daysAgo) { return Map.of("kind", "BP", "systolic", s, "diastolic", d, "pulse", 80, "measuredAt", now.minus(Duration.ofDays(daysAgo)).toString()); }
    Map<String, Object> sugar(int g, String when, int daysAgo) { return Map.of("kind", "SUGAR", "glucoseMgDl", g, "glucoseWhen", when, "measuredAt", now.minus(Duration.ofDays(daysAgo)).toString()); }

    @Test void homeReadingsReachTheDoctorAsATrend() throws Exception {
        String me = "p" + digits + ".patient", stranger = "p9807499999.patient";
        String p = ok(send("POST", "/api/patients", "rita.reception", Map.of("fullName", "Vinod Kolhe", "sex", "MALE", "ageYears", 62, "phone", digits, "confirmedNew", true)))
            .body().get("id").asString();
        String path = "/api/patient/records/" + p + "/home-readings";

        // checked on entry
        assertThat(send("POST", path, stranger, bp(130, 80, 0)).raw()).contains("patient-not-found");
        assertThat(send("POST", path, me, bp(80, 90, 0)).raw()).contains("bad-bp");
        assertThat(send("POST", path, me, bp(300, 90, 0)).status()).isEqualTo(400);
        assertThat(send("POST", path, me, Map.of("kind", "BP", "systolic", 130, "diastolic", 80, "measuredAt", now.plus(Duration.ofHours(2)).toString())).raw()).contains("bad-time");
        assertThat(send("POST", path, me, bp(130, 80, 31)).raw()).contains("bad-time");
        assertThat(send("POST", path, me, Map.of("kind", "SUGAR", "glucoseMgDl", 110, "measuredAt", now.toString())).raw()).contains("bad-sugar");

        // two weeks: BP 150/96, 146/94 in the last 7 days; 130/84, 128/82 before; a fasting sugar of 140 and one of 110; one wrong entry removed
        ok(send("POST", path, me, bp(150, 96, 1)));
        var high = ok(send("POST", path, me, bp(146, 94, 3))).body();
        assertThat(high.get("level").asString()).isEqualTo("HIGH");
        ok(send("POST", path, me, bp(130, 84, 10)));
        assertThat(ok(send("POST", path, me, bp(128, 82, 12))).body().get("level").asString()).isEqualTo("OK");
        ok(send("POST", path, me, sugar(140, "FASTING", 2)));
        ok(send("POST", path, me, sugar(110, "FASTING", 9)));
        assertThat(ok(send("POST", path, me, sugar(180, "AFTER_MEAL", 2))).body().get("level").asString()).isEqualTo("OK");
        var wrong = ok(send("POST", path, me, bp(210, 120, 0))).body();
        ok(send("POST", path + "/" + wrong.get("id").asString() + "/remove", me, null));
        assertThat(ok(send("GET", path, me, null)).body().size()).isEqualTo(7);

        // the doctor (and the nurse) see the trend; the desk does not
        assertThat(send("GET", "/api/patients/" + p + "/home-readings", "rita.reception", null).status()).isEqualTo(403);
        var t = ok(send("GET", "/api/patients/" + p + "/home-readings?days=30", "dev.doctor", null)).body();
        assertThat(t.get("readings").size()).isEqualTo(7);
        assertThat(t.get("bpCount7").asInt()).isEqualTo(2);
        assertThat(t.get("bpAverage7").asString()).isEqualTo("148/95");
        assertThat(t.get("bpAverage30").asString()).isEqualTo("139/89");   // (150+146+130+128)/4 = 138.5 → 139; (96+94+84+82)/4 = 89
        assertThat(t.get("bpHigh30").asInt()).isEqualTo(2);
        assertThat(t.get("fastingAverage30").asString()).isEqualTo("125");
        assertThat(t.get("sugarHigh30").asInt()).isEqualTo(1);
        assertThat(t.get("readings").get(0).get("systolic").asInt()).isEqualTo(150);   // newest first; the removed one is gone
        ok(send("GET", "/api/patients/" + p + "/home-readings", "nina.nurse", null));
        assertThat(app.sql("SELECT count(*) FROM audit_event WHERE action = 'home_readings.viewed' AND entity_id = ?::uuid").param(p).query(Long.class).single()).isEqualTo(2);
    }
}
