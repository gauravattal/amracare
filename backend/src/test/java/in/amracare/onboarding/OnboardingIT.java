package in.amracare.onboarding;

import in.amracare.staff.FakeStaffDirectory;
import in.amracare.staff.StaffDirectory;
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
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DEV-020 (handbook 9ag): "a new clinic is set up in under 30 minutes without our help": signup with the code to the
 * owner's mobile, then the setup checklist (hospital details, branches, departments, doctors) as that hospital's owner.
 */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class OnboardingIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired TestClock.Settable clock;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcClient jdbc;
    @Autowired StaffDirectory directory;
    final HttpClient http = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    /** Letters only, random enough that a hospital code never meets an earlier run's. */
    final String run = new Random().ints(8, 'a', 'z' + 1).collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString();

    @BeforeEach void setUp() { TestData.ensureSeeded(); clock.reset(); }
    @AfterEach void tearDown() { clock.reset(); }

    record Res(int status, JsonNode body, String raw) {}
    Res send(String method, String path, String token, String branch, Object body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "application/json");
        if (branch != null) b.header("X-Facility-Id", branch);
        if (token != null) b.header("Authorization", "Bearer " + token);
        if (!method.equals("GET")) b.header("Idempotency-Key", "k-" + UUID.randomUUID());
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        var r = http.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        return new Res(r.statusCode(), r.body().isBlank() ? null : json.readTree(r.body()), r.body());
    }
    Res ok(Res r) { assertThat(r.status()).as(r.raw()).isBetween(200, 201); return r; }
    Res refused(Res r, int status, String code) {
        assertThat(r.status()).as(r.raw()).isEqualTo(status);
        if (code != null) assertThat(r.raw()).contains(code);
        return r;
    }
    static String mobile() { return "98" + String.format("%08d", Math.floorMod(System.nanoTime() / 1000, 100_000_000L)); }
    Map<String, Object> signup(String code, String phone) {
        var m = new LinkedHashMap<String, Object>(Map.of("hospitalName", "Sai Clinic " + run, "kind", "CLINIC", "city", "Amravati",
            "branchName", "Rajapeth clinic", "ownerName", "Dr. Omkar Deshmukh", "ownerPhone", phone, "loginName", "Omkar", "lang", "mr"));
        if (code != null) m.put("code", code);
        return m;
    }
    /** The code the owner's mobile got (read from the message the new hospital sent). */
    String codeFor(String tenant) {
        return tx.execute(s -> {
            jdbc.sql("SELECT set_config('app.tenant_id', ?, true)").param(tenant).query(String.class).single();
            return jdbc.sql("SELECT params->>'code' FROM notification_message WHERE dedup_key = ?").param("signup-code:" + tenant).query(String.class).single();
        });
    }
    <T> T as(String tenant, String sql, Class<T> type, Object... params) {
        return tx.execute(s -> {
            jdbc.sql("SELECT set_config('app.tenant_id', ?, true)").param(tenant).query(String.class).single();
            return jdbc.sql(sql).params(params).query(type).single();
        });
    }

    @Test void aClinicSignsItselfUpWithTheCodeSentToTheOwner() throws Exception {
        String phone = mobile(), code = "sai" + run;
        // checks on what is typed
        refused(send("POST", "/api/signup/start", null, null, signup(code, "12345")), 422, "bad-phone");
        refused(send("POST", "/api/signup/start", null, null, signup("9sai", phone)), 422, "bad-code");
        var badLogin = signup(code, phone); badLogin.put("loginName", "1omkar");
        refused(send("POST", "/api/signup/start", null, null, badLogin), 422, "bad-login-name");

        var started = ok(send("POST", "/api/signup/start", null, null, signup(code, phone))).body();
        String id = started.get("signupId").asString();
        assertThat(started.get("username").asString()).isEqualTo(code + ".omkar");
        assertThat(started.get("phoneEnd").asString()).isEqualTo(phone.substring(6));
        assertThat(as(id, "SELECT status FROM tenant WHERE id = ?::uuid", String.class, id)).isEqualTo("PENDING");
        assertThat(as(id, "SELECT category || ':' || language FROM notification_message WHERE dedup_key = ?", String.class, "signup-code:" + id))
            .isEqualTo("otp:mr");
        // the short name is the hospital's alone
        refused(send("POST", "/api/signup/start", null, null, signup(code, mobile())), 422, "code-taken");

        String otp = codeFor(id);
        String wrongCode = otp.equals("000000") ? "111111" : "000000";
        refused(send("POST", "/api/signup/" + id + "/finish", null, null, Map.of("code", wrongCode, "password", "Strong-Pass-2026")), 422, "signup-code-wrong");
        assertThat(as(id, "SELECT attempts FROM tenant_signup WHERE tenant_id = ?::uuid", Integer.class, id)).isEqualTo(1);   // counted though refused
        refused(send("POST", "/api/signup/" + id + "/finish", null, null, Map.of("code", otp, "password", "short")), 422, "weak-password");
        assertThat(as(id, "SELECT count(*) FROM facility", Long.class)).isZero();                                              // nothing made yet

        var done = ok(send("POST", "/api/signup/" + id + "/finish", null, null, Map.of("code", otp, "password", "Strong-Pass-2026"))).body();
        assertThat(done.get("username").asString()).isEqualTo(code + ".omkar");
        assertThat(as(id, "SELECT status FROM tenant WHERE id = ?::uuid", String.class, id)).isEqualTo("ACTIVE");
        String branch = as(id, "SELECT id::text FROM facility", String.class);
        assertThat(as(id, "SELECT string_agg(series || '=' || prefix, ',' ORDER BY series) FROM number_series_config", String.class))
            .isEqualTo("mrn=SAI1,mrn-temp=TSA1");
        assertThat(as(id, "SELECT username || ' ' || status || ' ' || array_to_string(roles, ',') || ' ' || array_to_string(branch_ids, ',') FROM staff_member", String.class))
            .isEqualTo(code + ".omkar ACTIVE owner " + branch);
        // the owner's login, with the hospital, the branch, the mobile and the owner role
        var login = ((FakeStaffDirectory) directory).byUsername(code + ".omkar").orElseThrow();
        assertThat(login.enabled()).isTrue();
        assertThat(login.password()).isEqualTo("Strong-Pass-2026");
        assertThat(login.login().tenantId().toString()).isEqualTo(id);
        assertThat(login.login().branches()).containsExactly(UUID.fromString(branch));
        assertThat(login.login().roles()).containsExactly("owner");
        assertThat(login.login().phone()).isEqualTo("+91" + phone);
        assertThat(as(id, "SELECT params->>'username' FROM notification_message WHERE dedup_key = ?", String.class, "signup-welcome:" + id))
            .isEqualTo(code + ".omkar");
        assertThat(as(id, "SELECT action || ' ' || actor_id FROM audit_event WHERE entity_id = ?::uuid", String.class, id))
            .isEqualTo("tenant.signed_up system:signup");
        refused(send("POST", "/api/signup/" + id + "/finish", null, null, Map.of("code", otp, "password", "Strong-Pass-2026")), 422, "signup-done");

        // the new owner sets up the hospital
        String owner = "nora.owner~" + id + "~" + branch, reception = "rani.reception~" + id + "~" + branch;
        refused(send("GET", "/api/setup", reception, branch, null), 403, "SETTINGS_MANAGE");
        var list = ok(send("GET", "/api/setup", owner, branch, null)).body();
        assertThat(list.get("hospital").asString()).isEqualTo("Sai Clinic " + run);
        assertThat(list.get("done").asInt()).isZero();
        assertThat(list.get("required").asInt()).isEqualTo(6);

        ok(send("PUT", "/api/setup/hospital", owner, branch, Map.of("name", "Sai Clinic " + run, "city", "Amravati", "kind", "CLINIC", "phone", "0721 2551234")));
        refused(send("PUT", "/api/setup/branches/" + branch, owner, branch, Map.of("name", "Rajapeth clinic", "beds", 0, "active", true, "gstin", "123")), 422, "bad-gstin");
        ok(send("PUT", "/api/setup/branches/" + branch, owner, branch, Map.of("name", "Rajapeth clinic", "address", "Near Rajkamal Chowk, Amravati",
            "phone", "9822012345", "gstin", "27aaapl1234c1zv", "beds", 0, "active", true)));
        refused(send("PUT", "/api/setup/branches/" + branch, owner, branch, Map.of("name", "Rajapeth clinic", "beds", 0, "active", false)), 422, "last-branch");

        var dept = ok(send("POST", "/api/departments", owner, branch, Map.of("name", "General Medicine"))).body();
        refused(send("POST", "/api/departments", owner, branch, Map.of("name", "general medicine")), 422, "department-exists");
        var doctor = ok(send("POST", "/api/doctors", owner, branch, Map.of("fullName", "Dr. Kavita Joshi", "specialty", "General Medicine",
            "departmentId", dept.get("id").asString()))).body();
        assertThat(doctor.get("departmentId").asString()).isEqualTo(dept.get("id").asString());
        // a department of another hospital cannot be used
        var otherDept = ok(send("POST", "/api/departments", "ajay.admin", TestData.FACILITY_A.toString(), Map.of("name", "Dept " + run))).body();
        refused(send("POST", "/api/doctors", owner, branch, Map.of("fullName", "Dr. Other", "specialty", "General Medicine",
            "departmentId", otherDept.get("id").asString())), 422, "department-not-found");
        assertThat(ok(send("GET", "/api/departments", owner, branch, null)).body().get(0).get("doctors").asLong()).isEqualTo(1);

        var steps = ok(send("GET", "/api/setup", owner, branch, null)).body();
        Map<String, Boolean> state = new HashMap<>();
        steps.get("steps").forEach(s -> state.put(s.get("key").asString(), s.get("done").asBoolean()));
        assertThat(state).containsEntry("hospital", true).containsEntry("departments", true).containsEntry("doctors", true)
            .containsEntry("schedules", false).containsEntry("prices", false);

        // a second branch with its own patient numbers; the owner's login gets it
        refused(send("POST", "/api/setup/branches", owner, branch, Map.of("name", "Badnera clinic", "mrnPrefix", "SAI1")), 422, "prefix-in-use");
        var made = ok(send("POST", "/api/setup/branches", owner, branch, Map.of("name", "Badnera clinic", "mrnPrefix", "sai2", "beds", 4))).body();
        String second = made.get("branch").get("id").asString();
        assertThat(made.get("branch").get("mrnPrefix").asString()).isEqualTo("SAI2");
        assertThat(made.get("loginsUpdated").asInt()).isEqualTo(1);
        assertThat(((FakeStaffDirectory) directory).byUsername(code + ".omkar").orElseThrow().login().branches())
            .containsExactlyInAnyOrder(UUID.fromString(branch), UUID.fromString(second));
        refused(send("POST", "/api/setup/branches", owner, branch, Map.of("name", "badnera CLINIC", "mrnPrefix", "SAI3")), 422, "branch-exists");

        // the desk registers patients at both branches straight away
        for (String b : List.of(branch, second)) {
            var p = ok(send("POST", "/api/patients", "rani.reception~" + id + "~" + branch + "~" + second, b,
                Map.of("fullName", "Sunita Patil", "sex", "FEMALE", "ageYears", 34, "confirmedNew", true))).body();
            assertThat(p.get("number").asString()).startsWith(b.equals(branch) ? "SAI1/" : "SAI2/");
        }
        // Hospital A sees nothing of it
        assertThat(ok(send("GET", "/api/setup/branches", "ajay.admin", TestData.FACILITY_A.toString(), null)).raw()).doesNotContain("Badnera clinic");
    }

    @Test void codesExpireAndTriesAndSignupsAreLimited() throws Exception {
        String phone = mobile();
        var started = ok(send("POST", "/api/signup/start", null, null, signup(null, phone))).body();
        String id = started.get("signupId").asString();
        assertThat(started.get("username").asString()).isEqualTo("saiclinic" + run.substring(0, 5) + ".omkar");   // the short name from the name
        String otp = codeFor(id), wrong = otp.equals("000000") ? "111111" : "000000";
        for (int i = 1; i <= 4; i++)
            refused(send("POST", "/api/signup/" + id + "/finish", null, null, Map.of("code", wrong, "password", "Strong-Pass-2026")), 422, "signup-code-wrong");
        refused(send("POST", "/api/signup/" + id + "/finish", null, null, Map.of("code", wrong, "password", "Strong-Pass-2026")), 422, "signup-locked");
        refused(send("POST", "/api/signup/" + id + "/finish", null, null, Map.of("code", otp, "password", "Strong-Pass-2026")), 422, "signup-locked");

        // a fresh one expires after 15 minutes
        var again = ok(send("POST", "/api/signup/start", null, null, signup("x" + run, phone))).body();
        clock.advance(Duration.ofMinutes(16));
        refused(send("POST", "/api/signup/" + again.get("signupId").asString() + "/finish", null, null,
            Map.of("code", codeFor(again.get("signupId").asString()), "password", "Strong-Pass-2026")), 422, "signup-expired");
        // three signups a day per mobile
        ok(send("POST", "/api/signup/start", null, null, signup("y" + run, phone)));
        refused(send("POST", "/api/signup/start", null, null, signup("z" + run, phone)), 422, "signup-limit");
        refused(send("POST", "/api/signup/" + UUID.randomUUID() + "/finish", null, null, Map.of("code", "123456", "password", "Strong-Pass-2026")), 422, "signup-not-found");
    }
}
