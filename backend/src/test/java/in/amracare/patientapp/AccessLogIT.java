package in.amracare.patientapp;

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

/** DEV-093 done-when: EC-09 passes (handbook 9bj): the patient sees in the app who opened their record, with role,
 *  name and time; nobody else's record, and only for a record their number may open. */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class AccessLogIT extends DatabaseIT {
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
    void staff(String user, String name, String role) {
        app.sql("""
                INSERT INTO staff_member (id, tenant_id, user_id, username, full_name, phone, roles, branch_ids, status, created_at, created_by, created_name)
                VALUES (gen_random_uuid(), ?, ?, ?, ?, ?, ARRAY[?], ARRAY[?::uuid], 'ACTIVE', now(), 't', 'T')""")
            .params(TestData.TENANT_A, user, "acl" + run + "." + user, name, "+9196" + String.format("%08d", Math.abs(user.hashCode()) % 100000000), role, A).update();
    }

    @Test void ec09ThePatientSeesWhoOpenedTheirRecordWithRoleNameAndTime() throws Exception {
        String me = "p" + digits + ".patient", stranger = "p9807599999.patient";
        String doc = "sneha" + run, desk = "rani" + run;
        staff(doc, "Dr. Sneha Kale " + run, "doctor");
        staff(desk, "Rani Gawande " + run, "reception");
        String p = ok(send("POST", "/api/patients", "rita.reception", Map.of("fullName", "Meena Bansod", "sex", "FEMALE", "ageYears", 47, "phone", digits, "confirmedNew", true)))
            .body().get("id").asString();
        String other = ok(send("POST", "/api/patients", "rita.reception", Map.of("fullName", "Other Person " + run, "sex", "MALE", "ageYears", 50, "confirmedNew", true)))
            .body().get("id").asString();

        ok(send("GET", "/api/patients/" + p, desk + ".reception", null));            // the desk opens her details
        ok(send("GET", "/api/patients/" + p + "/vitals", doc + ".doctor", null));     // the doctor her readings, twice
        ok(send("GET", "/api/patients/" + p + "/vitals", doc + ".doctor", null));
        ok(send("GET", "/api/patients/" + p + "/lab-results", doc + ".doctor", null));
        ok(send("GET", "/api/patients/" + other, doc + ".doctor", null));             // someone else's record
        assertThat(send("GET", "/api/patients/" + p + "/vitals", desk + ".reception", null).status()).isEqualTo(403);   // refused: nothing shown, nothing logged

        assertThat(send("GET", "/api/patient/records/" + p + "/access-log", stranger, null).raw()).contains("patient-not-found");
        var log = ok(send("GET", "/api/patient/records/" + p + "/access-log", me, null)).body();
        List<String> lines = new ArrayList<>();
        for (var a : log) lines.add(a.get("name").asString() + " | " + a.get("roles").get(0).asString() + " | " + a.get("what").asString() + " | " + a.get("times").asInt());
        assertThat(lines).containsExactlyInAnyOrder(
            "Rani Gawande " + run + " | reception | details | 1",
            "Dr. Sneha Kale " + run + " | doctor | vitals | 2",
            "Dr. Sneha Kale " + run + " | doctor | lab-results | 1");
        for (var a : log) {
            assertThat(Instant.parse(a.get("at").asString())).isBetween(now.minusSeconds(60), Instant.now().plusSeconds(5));
            assertThat(a.get("branch").asString()).isNotBlank();
        }
        // the log cannot be changed by the app
        assertThat(catchThrowable(() -> app.sql("UPDATE access_log SET actor_id = 'x' WHERE patient_id = ?::uuid").param(p).update())).isNotNull();
    }
}
