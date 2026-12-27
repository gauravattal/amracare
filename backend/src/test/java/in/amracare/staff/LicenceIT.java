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
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.*;
import java.time.*;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/** DEV-080 done-when: EC-55 passes (handbook 9be) — reminders 60 and 15 days before a staff licence ends; an expired
 *  licence holds back the role that needs it until the renewal is recorded. */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class LicenceIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired TestClock.Settable clock;
    @Autowired LicenceJob job;
    final HttpClient http = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    static final String A = TestData.FACILITY_A.toString();
    static JdbcClient app;
    final String run = UUID.randomUUID().toString().substring(0, 6).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "x");

    @BeforeEach void setUp() {
        TestData.ensureSeeded();
        if (app == null) {
            app = JdbcClient.create(new SingleConnectionDataSource(DatabaseIT.jdbcUrl(), "amracare_app", "amracare", true));
            app.sql("SELECT set_config('app.tenant_id', ?, false)").param(TestData.TENANT_A.toString()).query(String.class).single();
        }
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

    String staff(String user, String name, String role) {
        String id = UUID.randomUUID().toString();
        app.sql("""
                INSERT INTO staff_member (id, tenant_id, user_id, username, full_name, phone, roles, branch_ids, status, created_at, created_by, created_name)
                VALUES (?::uuid, ?, ?, ?, ?, ?, ARRAY[?], ARRAY[?::uuid], 'ACTIVE', now(), 't', 'T')""")
            .params(id, TestData.TENANT_A, user, "lic" + run + "." + user, name, "+9197" + String.format("%08d", Math.abs(user.hashCode()) % 100000000), role,
                TestData.FACILITY_A.toString()).update();
        return id;
    }
    JsonNode row(JsonNode list, String staffId) {
        for (var l : list) if (l.get("staffId").asString().equals(staffId)) return l;
        throw new AssertionError("no licence row for " + staffId + ": " + list);
    }
    long sent(String code, String licenceId, String stage) {
        return app.sql("SELECT count(*) FROM notification_message WHERE template_code = ? AND dedup_key = ?")
            .params(code, "licence:" + licenceId + ":" + stage).query(Long.class).single();
    }
    List<String> permissions(String token) throws Exception {
        List<String> out = new ArrayList<>();
        for (var p : ok(send("GET", "/api/me", token, null)).body().get("permissions")) out.add(p.asString());
        return out;
    }

    @Test void ec55RemindersBeforeExpiryAndAnExpiredLicenceHoldsTheRoleBack() throws Exception {
        clock.setIst(LocalDateTime.of(2029, 1, 1, 10, 0));
        String pharm = "pooja" + run, nurse = "nikita" + run;
        String p = staff(pharm, "Pooja Raut " + run, "pharmacist");
        String n = staff(nurse, "Nikita Wankhade " + run, "nurse");

        // only staff managers record licences; everyone sees their own
        assertThat(send("GET", "/api/staff-licences", pharm + ".pharmacist", null).status()).isEqualTo(403);
        assertThat(send("POST", "/api/staff/" + p + "/licences", pharm + ".pharmacist",
            Map.of("kind", "PHARMACY_COUNCIL", "number", "MSPC-1", "council", "Maharashtra State Pharmacy Council", "validUntil", "2029-12-31")).status()).isEqualTo(403);
        var list = ok(send("GET", "/api/staff-licences", "admin.admin", null)).body();
        assertThat(row(list, p).get("state").asString()).isEqualTo("MISSING");
        assertThat(row(list, n).get("kind").asString()).isEqualTo("NURSING_COUNCIL");

        // pharmacist licence ends 2 March 2029 (60 days away); nurse licence well in date
        list = ok(send("POST", "/api/staff/" + p + "/licences", "admin.admin",
            Map.of("kind", "PHARMACY_COUNCIL", "number", "MSPC-" + run, "council", "Maharashtra State Pharmacy Council", "validUntil", "2029-03-02"))).body();
        ok(send("POST", "/api/staff/" + n + "/licences", "admin.admin",
            Map.of("kind", "NURSING_COUNCIL", "number", "MNC-" + run, "council", "Maharashtra Nursing Council", "validUntil", "2030-06-30")));
        var pl = row(list, p);
        String lid = pl.get("id").asString();
        assertThat(pl.get("state").asString()).isEqualTo("DUE_60");
        assertThat(pl.get("daysLeft").asInt()).isEqualTo(60);
        assertThat(sent("staff.licence_due", lid, "60")).isEqualTo(1);       // the 60-day reminder goes at once
        assertThat(app.sql("SELECT params::text FROM notification_message WHERE dedup_key = ?").param("licence:" + lid + ":60").query(String.class).single())
            .contains("pharmacy council licence").contains("02-03-2029");
        job.runFor(TestData.TENANT_A);
        assertThat(sent("staff.licence_due", lid, "60")).isEqualTo(1);       // once only

        // 15 days before: the second reminder; the role still works
        clock.setIst(LocalDateTime.of(2029, 2, 15, 10, 0));
        job.runFor(TestData.TENANT_A);
        assertThat(sent("staff.licence_due", lid, "15")).isEqualTo(1);
        assertThat(permissions(pharm + ".pharmacist")).contains("DISPENSE");

        // the day after it ends: the pharmacist role is held back everywhere
        clock.setIst(LocalDateTime.of(2029, 3, 3, 9, 0));
        job.runFor(TestData.TENANT_A);
        assertThat(sent("staff.licence_expired", lid, "expired")).isEqualTo(1);
        assertThat(permissions(pharm + ".pharmacist")).doesNotContain("DISPENSE", "STOCK_ADJUST", "BILL_CREATE");
        var me = ok(send("GET", "/api/me", pharm + ".pharmacist", null)).body();
        assertThat(me.get("roles").size()).isZero();
        assertThat(send("GET", "/api/roster?from=2029-03-03&to=2029-03-03", pharm + ".pharmacist", null).status()).isEqualTo(403);
        var mine = ok(send("GET", "/api/me/licences", pharm + ".pharmacist", null)).body();
        assertThat(mine.get("heldRoles").get(0).asString()).isEqualTo("pharmacist");
        assertThat(mine.get("licences").get(0).get("state").asString()).isEqualTo("EXPIRED");
        // the nurse, in date, keeps her role
        assertThat(permissions(nurse + ".nurse")).contains("VITALS_WRITE");
        list = ok(send("GET", "/api/staff-licences", "admin.admin", null)).body();
        assertThat(row(list, p).get("roleHeld").asBoolean()).isTrue();
        assertThat(row(list, n).get("roleHeld").asBoolean()).isFalse();

        // recording the renewal lifts the hold at once
        list = ok(send("POST", "/api/staff/" + p + "/licences", "admin.admin",
            Map.of("kind", "PHARMACY_COUNCIL", "number", "MSPC-" + run, "council", "Maharashtra State Pharmacy Council", "validUntil", "2034-03-02"))).body();
        assertThat(row(list, p).get("state").asString()).isEqualTo("VALID");
        assertThat(row(list, p).get("roleHeld").asBoolean()).isFalse();
        assertThat(permissions(pharm + ".pharmacist")).contains("DISPENSE");
        // licences are kept: the expired one is still on file
        assertThat(app.sql("SELECT count(*) FROM staff_licence WHERE staff_id = ?::uuid").param(p).query(Long.class).single()).isEqualTo(2);
        assertThat(app.sql("SELECT count(*) FROM audit_event WHERE action = 'staff.licence_recorded' AND entity_id = ?::uuid").param(p).query(Long.class).single()).isEqualTo(2);
    }

    @Test void aLicenceCannotRunPastTenYears() throws Exception {
        clock.setIst(LocalDateTime.of(2029, 1, 1, 10, 0));
        String p = staff("ten" + run, "Ten Years " + run, "doctor");
        var r = send("POST", "/api/staff/" + p + "/licences", "admin.admin",
            Map.of("kind", "MEDICAL_COUNCIL", "number", "MMC-1", "council", "Maharashtra Medical Council", "validUntil", "2040-01-01"));
        assertThat(r.status()).isEqualTo(422);
    }
}
