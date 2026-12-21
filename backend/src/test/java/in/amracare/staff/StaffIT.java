package in.amracare.staff;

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
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DEV-021 (handbook 9ah): "Owner invites, edits and disables staff; changes audited". A hospital is made by signup so
 * its owner has a real staff record and login (in memory: FakeStaffDirectory).
 */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class StaffIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired TestClock.Settable clock;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcClient jdbc;
    @Autowired StaffDirectory directory;
    final HttpClient http = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    final String run = new Random().ints(8, 'a', 'z' + 1).collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString();
    String tenant, branch, owner, ownerId, code;

    FakeStaffDirectory fake() { return (FakeStaffDirectory) directory; }

    @BeforeEach void setUp() throws Exception {
        TestData.ensureSeeded();
        clock.reset();
        code = "st" + run;
        String phone = mobile();
        var started = ok(send("POST", "/api/signup/start", null, Map.of("hospitalName", "Staff Clinic " + run, "kind", "CLINIC", "city", "Amravati",
            "branchName", "Main " + run, "ownerName", "Dr. Owner One", "ownerPhone", phone, "code", code, "loginName", "owner", "lang", "en"))).body();
        tenant = started.get("signupId").asString();
        String otp = as("SELECT params->>'code' FROM notification_message WHERE dedup_key = ?", String.class, "signup-code:" + tenant);
        ok(send("POST", "/api/signup/" + tenant + "/finish", null, Map.of("code", otp, "password", "Strong-Pass-2026")));
        branch = as("SELECT id::text FROM facility", String.class);
        ownerId = fake().byUsername(code + ".owner").orElseThrow().id();
        owner = token(ownerId, "owner");
    }
    @AfterEach void tearDown() { clock.reset(); }

    String token(String user, String role) { return user + "." + role + "~" + tenant + "~" + branch; }
    static String mobile() { return "97" + String.format("%08d", Math.floorMod(System.nanoTime() / 1000, 100_000_000L)); }

    record Res(int status, JsonNode body, String raw, HttpHeaders headers) {}
    Res send(String method, String path, String token, Object body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "application/json");
        if (branch != null) b.header("X-Facility-Id", branch);
        if (token != null) b.header("Authorization", "Bearer " + token);
        if (!method.equals("GET")) b.header("Idempotency-Key", "k-" + UUID.randomUUID());
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        var r = http.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        boolean isJson = r.headers().firstValue("Content-Type").orElse("").contains("json");
        return new Res(r.statusCode(), isJson && !r.body().isBlank() ? json.readTree(r.body()) : null, r.body(), r.headers());
    }
    Res page(String path, Map<String, String> form) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        if (form == null) b.GET();
        else b.header("Content-Type", "application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(String.join("&",
            form.entrySet().stream().map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8)).toList())));
        var r = http.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        return new Res(r.statusCode(), null, r.body(), r.headers());
    }
    Res ok(Res r) { assertThat(r.status()).as(r.raw()).isBetween(200, 201); return r; }
    Res refused(Res r, int status, String code) {
        assertThat(r.status()).as(r.raw()).isEqualTo(status);
        if (code != null) assertThat(r.raw()).contains(code);
        return r;
    }
    <T> T as(String sql, Class<T> type, Object... params) {
        return tx.execute(s -> {
            jdbc.sql("SELECT set_config('app.tenant_id', ?, true)").param(tenant).query(String.class).single();
            return jdbc.sql(sql).params(params).query(type).single();
        });
    }
    /** The path of the newest invitation link sent to a mobile. */
    String linkTo(String phone10) {
        String link = as("SELECT params->>'link' FROM notification_message WHERE template_code = 'staff.invite' AND phone = ? ORDER BY created_at DESC, id DESC LIMIT 1",
            String.class, "+91" + phone10);
        return URI.create(link).getPath();
    }
    Map<String, Object> invite(String name, String phone, String login, List<String> roles, List<String> branches) {
        return new LinkedHashMap<>(Map.of("fullName", name, "phone", phone, "loginName", login, "roles", roles, "branchIds", branches, "lang", "mr"));
    }

    @Test void theOwnerInvitesChangesAndTurnsOffStaffAndEveryChangeIsRecorded() throws Exception {
        refused(send("GET", "/api/staff", token("rani", "reception"), null), 403, "STAFF_MANAGE");
        var list = ok(send("GET", "/api/staff", owner, null)).body();
        assertThat(list.size()).isEqualTo(1);
        assertThat(list.get(0).get("me").asBoolean()).isTrue();

        // invite a receptionist: the login is made switched off; the link goes to her mobile
        String ritaPhone = mobile();
        refused(send("POST", "/api/staff", owner, invite("Rita Wankhede", ritaPhone, "1rita", List.of("reception"), List.of(branch))), 422, "bad-login-name");
        refused(send("POST", "/api/staff", owner, invite("Rita Wankhede", ritaPhone, "rita", List.of("reception"), List.of(TestData.FACILITY_A.toString()))), 422, "staff-branch");
        var rita = ok(send("POST", "/api/staff", owner, invite("Rita Wankhede", ritaPhone, "Rita", List.of("reception"), List.of(branch)))).body();
        String ritaId = rita.get("id").asString();
        assertThat(rita.get("username").asString()).isEqualTo(code + ".rita");
        assertThat(rita.get("status").asString()).isEqualTo("INVITED");
        assertThat(rita.get("linkExpiresAt").isNull()).isFalse();
        var login = fake().byUsername(code + ".rita").orElseThrow();
        assertThat(login.enabled()).isFalse();
        assertThat(login.password()).isNull();
        assertThat(login.login().roles()).containsExactly("reception");
        assertThat(login.login().phone()).isEqualTo("+91" + ritaPhone);
        refused(send("POST", "/api/staff", owner, invite("Another Rita", mobile(), "rita", List.of("reception"), List.of(branch))), 422, "login-name-taken");

        // her link: a plain page, the password chosen twice, then the login is on and the link is spent
        String path = linkTo(ritaPhone);
        assertThat(path).matches("/api/join/[A-Za-z0-9_-]{32}");
        var form = page(path, null);
        assertThat(form.status()).isEqualTo(200);
        assertThat(form.raw()).contains("<html lang=\"mr\"").contains(code + ".rita").contains("Staff Clinic " + run).doesNotContain("<script");
        assertThat(form.headers().firstValue("Content-Security-Policy").orElse("")).contains("default-src 'none'");
        var differ = page(path, Map.of("password", "Rita-Pass-2026", "again", "Rita-Pass-2027"));
        assertThat(differ.status()).isEqualTo(422);
        assertThat(differ.raw()).contains("दोन्ही पासवर्ड सारखे नाहीत");
        assertThat(page(path, Map.of("password", "short", "again", "short")).status()).isEqualTo(422);
        var done = page(path, Map.of("password", "Rita-Pass-2026", "again", "Rita-Pass-2026"));
        assertThat(done.status()).as(done.raw()).isEqualTo(200);
        assertThat(done.raw()).contains(code + ".rita");
        assertThat(fake().byUsername(code + ".rita").orElseThrow().enabled()).isTrue();
        assertThat(fake().byUsername(code + ".rita").orElseThrow().password()).isEqualTo("Rita-Pass-2026");
        assertThat(page(path, null).status()).isEqualTo(404);                                             // used once
        assertThat(ok(send("GET", "/api/staff", owner, null)).raw()).contains("\"status\":\"ACTIVE\"");

        // a change: more roles, a second branch, a new mobile (the old one is told)
        String second = ok(send("POST", "/api/setup/branches", owner, Map.of("name", "Second " + run, "mrnPrefix", "STB2"))).body().get("branch").get("id").asString();
        var current = ok(send("GET", "/api/staff", owner, null)).body();
        int version = 0;
        for (JsonNode s : current) if (s.get("id").asString().equals(ritaId)) version = s.get("version").asInt();
        String newPhone = mobile();
        refused(send("PUT", "/api/staff/" + ritaId, owner, Map.of("fullName", "Rita Wankhede", "phone", newPhone, "roles", List.of("reception", "billing"),
            "branchIds", List.of(branch, second), "version", version + 5)), 422, "changed-by-someone-else");
        var changed = ok(send("PUT", "/api/staff/" + ritaId, owner, Map.of("fullName", "Rita Wankhede", "phone", newPhone, "roles", List.of("reception", "billing"),
            "branchIds", List.of(branch, second), "version", version))).body();
        assertThat(changed.get("roles").toString()).contains("billing");
        login = fake().byUsername(code + ".rita").orElseThrow();
        assertThat(login.login().roles()).containsExactlyInAnyOrder("reception", "billing");
        assertThat(login.login().branches()).hasSize(2);
        assertThat(login.login().phone()).isEqualTo("+91" + newPhone);
        assertThat(as("SELECT params->>'phoneEnd' FROM notification_message WHERE template_code = 'staff.phone_changed' AND phone = ?", String.class, "+91" + ritaPhone))
            .isEqualTo(newPhone.substring(6));

        // turned off with a reason: the login is off; turned on again: on
        refused(send("POST", "/api/staff/" + ritaId + "/disable", owner, Map.of("reason", "no")), 400, null);
        var off = ok(send("POST", "/api/staff/" + ritaId + "/disable", owner, Map.of("reason", "Left the hospital"))).body();
        assertThat(off.get("status").asString()).isEqualTo("DISABLED");
        assertThat(off.get("disabledReason").asString()).isEqualTo("Left the hospital");
        assertThat(fake().byUsername(code + ".rita").orElseThrow().enabled()).isFalse();
        refused(send("POST", "/api/staff/" + ritaId + "/link", owner, Map.of("lang", "en")), 422, "staff-disabled");
        assertThat(ok(send("POST", "/api/staff/" + ritaId + "/enable", owner, null)).body().get("status").asString()).isEqualTo("ACTIVE");
        assertThat(fake().byUsername(code + ".rita").orElseThrow().enabled()).isTrue();

        // every change, newest first, with who did it
        var history = ok(send("GET", "/api/staff/" + ritaId + "/history", owner, null)).body();
        List<String> actions = new ArrayList<>();
        history.forEach(h -> actions.add(h.get("action").asString()));
        assertThat(actions).containsExactly("staff.enabled", "staff.disabled", "staff.updated", "staff.password_set", "staff.invited");
        assertThat(history.get(1).get("details").get("reason").asString()).isEqualTo("Left the hospital");
        assertThat(history.get(2).get("details").get("rolesBefore").toString()).contains("reception");
        assertThat(history.get(2).get("byName").asString()).isEqualTo("Test " + ownerId);
        assertThat(history.get(3).get("byName").asString()).isEqualTo("Rita Wankhede");                 // she chose her password herself
    }

    @Test void ownersAloneManageOwnersAndAdminsAndTheHospitalKeepsAnOwner() throws Exception {
        String admin = token("adam", "admin");
        // admins invite other staff, but not owners or admins
        refused(send("POST", "/api/staff", admin, invite("New Owner", mobile(), "newowner", List.of("owner"), List.of(branch))), 403, "staff-owner-only");
        refused(send("POST", "/api/staff", admin, invite("New Admin", mobile(), "newadmin", List.of("admin"), List.of(branch))), 403, "staff-owner-only");
        ok(send("POST", "/api/staff", admin, invite("Nina Nurse", mobile(), "nina", List.of("nurse"), List.of(branch))));

        // a second owner, who joins
        String phone2 = mobile();
        var two = ok(send("POST", "/api/staff", owner, invite("Dr. Owner Two", phone2, "owner2", List.of("owner", "doctor"), List.of(branch)))).body();
        page(linkTo(phone2), Map.of("password", "Owner-Two-2026", "again", "Owner-Two-2026"));
        String owner2 = token(fake().byUsername(code + ".owner2").orElseThrow().id(), "owner");
        // an admin cannot change or turn off an owner
        refused(send("POST", "/api/staff/" + two.get("id").asString() + "/disable", admin, Map.of("reason", "Trying my luck")), 403, "staff-owner-only");

        // nobody turns off their own login or takes away their own owner role
        String ownerRow = as("SELECT id::text FROM staff_member WHERE user_id = ?", String.class, ownerId);
        refused(send("POST", "/api/staff/" + ownerRow + "/disable", owner, Map.of("reason", "Going away")), 422, "staff-self");
        int v = as("SELECT version FROM staff_member WHERE id = ?::uuid", Integer.class, ownerRow);
        refused(send("PUT", "/api/staff/" + ownerRow, owner, Map.of("fullName", "Dr. Owner One", "phone", as("SELECT phone FROM staff_member WHERE id = ?::uuid", String.class, ownerRow),
            "roles", List.of("doctor"), "branchIds", List.of(branch), "version", v)), 422, "staff-self");
        // the second owner turns the first off; then nobody may turn off the last active owner
        ok(send("POST", "/api/staff/" + ownerRow + "/disable", owner2, Map.of("reason", "Sold his share")));
        refused(send("POST", "/api/staff/" + two.get("id").asString() + "/disable", token("zed", "owner"), Map.of("reason", "Leaves no owner")), 422, "last-owner");

        // a doctor's own login: linked once, and only with the doctor role
        String doctor = ok(send("POST", "/api/doctors", owner2, Map.of("fullName", "Dr. Kavita Joshi", "specialty", "General Medicine"))).body().get("id").asString();
        var bad = invite("Dr. Kavita Joshi", mobile(), "kavita", List.of("nurse"), List.of(branch)); bad.put("doctorId", doctor);
        refused(send("POST", "/api/staff", owner2, bad), 422, "staff-doctor-role");
        var good = invite("Dr. Kavita Joshi", mobile(), "kavita", List.of("doctor"), List.of(branch)); good.put("doctorId", doctor);
        var kavita = ok(send("POST", "/api/staff", owner2, good)).body();
        assertThat(kavita.get("doctorName").asString()).isEqualTo("Dr. Kavita Joshi");
        assertThat(as("SELECT user_id FROM doctor WHERE id = ?::uuid", String.class, doctor)).isEqualTo(fake().byUsername(code + ".kavita").orElseThrow().id());
        var again = invite("Dr. K Joshi", mobile(), "kjoshi", List.of("doctor"), List.of(branch)); again.put("doctorId", doctor);
        refused(send("POST", "/api/staff", owner2, again), 422, "doctor-linked");
        // an invitation turned off and on stays an invitation, its login still off
        String kId = kavita.get("id").asString();
        ok(send("POST", "/api/staff/" + kId + "/disable", owner2, Map.of("reason", "Joining next month")));
        assertThat(ok(send("POST", "/api/staff/" + kId + "/enable", owner2, null)).body().get("status").asString()).isEqualTo("INVITED");
        assertThat(fake().byUsername(code + ".kavita").orElseThrow().enabled()).isFalse();
        // a new link: the old one stops; links last 3 days
        String first = linkTo(kavita.get("phone").asString().substring(3));
        ok(send("POST", "/api/staff/" + kId + "/link", owner2, Map.of("lang", "hi")));
        assertThat(page(first, null).status()).isEqualTo(404);
        String fresh = linkTo(kavita.get("phone").asString().substring(3));
        assertThat(page(fresh, null).raw()).contains("<html lang=\"hi\"");
        clock.advance(Duration.ofHours(73));
        assertThat(page(fresh, null).status()).isEqualTo(404);
        // another hospital sees none of these
        branch = TestData.FACILITY_A.toString();                          // Hospital A's owner, at Hospital A's branch
        assertThat(ok(send("GET", "/api/staff", "omkar.owner", null)).raw()).doesNotContain(code + ".");
    }
}
