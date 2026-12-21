package in.amracare.supportaccess;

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
 * DEV-048, EC-68: "Support engineer needs to debug a tenant → time-limited access approved by the tenant owner;
 * every action logged and visible to the tenant" (handbook 9ae).
 */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class SupportIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired TestClock.Settable clock;
    @Autowired NumberSeries numbers;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcClient jdbc;
    final HttpClient http = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    static final String A = TestData.FACILITY_A.toString();
    static final String OWNER = "omkar.owner", OLGA = "olga.platform-ops", PETE = "pete.platform-ops";
    /** Letters only (patient names), random enough not to meet an earlier run's. */
    final String run = new java.util.Random().ints(8, 'a', 'z' + 1).collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString();

    @BeforeEach void setUp() throws Exception {
        TestData.ensureSeeded();
        for (var s : Map.of("mrn", "TA1", "mrn-temp", "TT1").entrySet()) {
            try { numbers.configure(TestData.TENANT_A, TestData.FACILITY_A, s.getKey(), s.getValue()); }
            catch (UserError e) { if (!e.code().equals("series-exists")) throw e; }
        }
        clock.reset();
        endAll();
    }
    @AfterEach void tearDown() throws Exception { clock.reset(); endAll(); }

    /** One access may be open at a time, so each test starts with none. */
    void endAll() throws Exception {
        for (JsonNode g : ok(send("GET", "/api/support/grants", OWNER, null)).body())
            if (g.get("state").asString().equals("ACTIVE")) ok(send("POST", "/api/support/grants/" + g.get("id").asString() + "/revoke", OWNER, null));
    }

    record Res(int status, JsonNode body, String raw) {}
    Res send(String method, String path, String token, Object body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "application/json").header("X-Facility-Id", A);
        if (token != null) b.header("Authorization", "Bearer " + token);
        if (!method.equals("GET")) b.header("Idempotency-Key", "k-" + UUID.randomUUID());
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        var r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        return new Res(r.statusCode(), r.body().isBlank() ? null : json.readTree(r.body()), r.body());
    }
    Res ok(Res r) { assertThat(r.status()).as(r.raw()).isBetween(200, 201); return r; }
    Res refused(Res r, int status, String code) {
        assertThat(r.status()).as(r.raw()).isEqualTo(status);
        if (code != null) assertThat(r.raw()).contains(code);
        return r;
    }
    JsonNode grant(String scope, int hours) throws Exception {
        return ok(send("POST", "/api/support/grants", OWNER, Map.of("reason", "Bills print twice " + run, "scope", scope, "hours", hours))).body();
    }
    String engineerSql(String sql, Object... params) {
        return tx.execute(s -> jdbc.sql(sql).params(params).query(String.class).optional().orElse(null));
    }

    @Test void theOwnerApprovesSupportForALimitedTimeAndSeesEverythingItLookedAt() throws Exception {
        // without the owner's approval support sees nothing; only the owner can approve
        refused(send("GET", "/api/support/console/" + UUID.randomUUID() + "/overview", OLGA, null), 403, "support-not-yours");
        refused(send("GET", "/api/support/console/sessions", "ajay.admin", null), 403, null);        // staff are not support
        refused(send("POST", "/api/support/grants", "ajay.admin", Map.of("reason", "Please look", "scope", "SYSTEM", "hours", 4)), 403, "SUPPORT_GRANT");
        refused(send("POST", "/api/support/grants", OWNER, Map.of("reason", "Please look", "scope", "SYSTEM", "hours", 5)), 422, "support-hours");

        var made = grant("SYSTEM", 4);
        String id = made.get("grant").get("id").asString(), code = made.get("code").asString();
        assertThat(code).matches("[A-Z2-9]{4}-[A-Z2-9]{4}-[A-Z2-9]{4}");
        assertThat(made.get("grant").get("state").asString()).isEqualTo("ACTIVE");
        assertThat(Duration.between(java.time.Instant.parse(made.get("grant").get("createdAt").asString()),
            java.time.Instant.parse(made.get("grant").get("endsAt").asString()))).isEqualTo(Duration.ofHours(4));
        // the code is shown once: the list never carries it, and only its SHA-256 is kept
        assertThat(ok(send("GET", "/api/support/grants", OWNER, null)).raw()).doesNotContain(code);
        String hash = tx.execute(s -> {
            jdbc.sql("SELECT set_config('app.tenant_id', ?, true)").param(TestData.TENANT_A.toString()).query(String.class).single();
            return jdbc.sql("SELECT code_hash FROM support_grant WHERE id = ?::uuid").param(id).query(String.class).single();
        });
        assertThat(hash).isEqualTo(Support.sha256(code.replace("-", ""))).doesNotContain(code.replace("-", ""));
        refused(send("POST", "/api/support/grants", OWNER, Map.of("reason", "Second one", "scope", "SYSTEM", "hours", 1)), 422, "support-grant-active");

        // a wrong code is refused; the right one (typed loosely) binds the access to Olga
        refused(send("POST", "/api/support/console/claim", OLGA, Map.of("code", "AAAA-BBBB-CCCC")), 403, "support-code-wrong");
        var session = ok(send("POST", "/api/support/console/claim", OLGA, Map.of("code", code.toLowerCase().replace("-", " ")))).body();
        assertThat(session.get("grantId").asString()).isEqualTo(id);
        assertThat(session.get("hospital").asString()).isEqualTo("Hospital A");
        assertThat(session.get("scope").asString()).isEqualTo("SYSTEM");
        // a second engineer cannot use the same code or the grant
        refused(send("POST", "/api/support/console/claim", PETE, Map.of("code", code)), 403, "support-code-used");
        refused(send("GET", "/api/support/console/" + id + "/overview", PETE, null), 403, "support-not-yours");
        assertThat(ok(send("GET", "/api/support/console/sessions", PETE, null)).body().size()).isZero();
        assertThat(ok(send("GET", "/api/support/console/sessions", OLGA, null)).body().get(0).get("grantId").asString()).isEqualTo(id);

        // the read-only console
        var overview = ok(send("GET", "/api/support/console/" + id + "/overview", OLGA, null)).body();
        assertThat(overview.get("hospital").asString()).isEqualTo("Hospital A");
        assertThat(overview.get("patients").asLong()).isNotNegative();
        assertThat(overview.get("branches").toString()).contains("\"");
        assertThat(overview.get("settings").has("messagesWithoutApp")).isTrue();
        assertThat(overview.toString()).doesNotContain("Clinic B");
        ok(send("GET", "/api/support/console/" + id + "/messages", OLGA, null));
        var activity = ok(send("GET", "/api/support/console/" + id + "/activity", OLGA, null)).body();
        assertThat(activity.toString()).doesNotContain("omkar").doesNotContain("\"details\"");          // what happened, not who or what was in it
        // patient lookup needs the PATIENTS scope
        refused(send("GET", "/api/support/console/" + id + "/patients?q=Pat", OLGA, null), 403, "support-scope");

        // the owner sees each thing support looked at, in the hospital's own audit log
        var seen = ok(send("GET", "/api/support/grants/" + id + "/activity", OWNER, null)).body();
        List<String> actions = new ArrayList<>();
        seen.forEach(a -> actions.add(a.get("action").asString()));
        assertThat(actions).containsExactly("support.viewed_activity", "support.viewed_messages", "support.viewed_overview", "support.session_started");
        assertThat(seen.get(0).get("engineer").asString()).isNotBlank();
        var listed = ok(send("GET", "/api/support/grants", OWNER, null)).body().get(0);
        assertThat(listed.get("claimedName").isNull()).isFalse();
        assertThat(listed.get("lastUsedAt").isNull()).isFalse();
        String actor = tx.execute(s -> {
            jdbc.sql("SELECT set_config('app.tenant_id', ?, true)").param(TestData.TENANT_A.toString()).query(String.class).single();
            return jdbc.sql("SELECT actor_id || ' ' || array_to_string(actor_roles, ',') FROM audit_event WHERE details->>'grant' = ? AND action = 'support.viewed_overview'")
                .param(id).query(String.class).single();
        });
        assertThat(actor).isEqualTo("support:olga platform-ops");

        // the owner ends it: access stops at once
        ok(send("POST", "/api/support/grants/" + id + "/revoke", OWNER, null));
        refused(send("GET", "/api/support/console/" + id + "/overview", OLGA, null), 403, "support-ended");
        refused(send("POST", "/api/support/console/claim", OLGA, Map.of("code", code)), 403, "support-ended");
        assertThat(ok(send("GET", "/api/support/console/sessions", OLGA, null)).body().size()).isZero();
        assertThat(ok(send("GET", "/api/support/grants", OWNER, null)).body().get(0).get("state").asString()).isEqualTo("REVOKED");
    }

    @Test void accessEndsByItselfAndPatientLookupOnlyWhenAllowed() throws Exception {
        String name = "Supportlookup " + run;
        ok(send("POST", "/api/patients", "rita.reception", Map.of("fullName", name, "sex", "FEMALE", "ageYears", 33, "confirmedNew", true)));
        var made = grant("PATIENTS", 1);
        String id = made.get("grant").get("id").asString();
        ok(send("POST", "/api/support/console/claim", OLGA, Map.of("code", made.get("code").asString())));

        refused(send("GET", "/api/support/console/" + id + "/patients?q=ab", OLGA, null), 422, "support-query");
        var found = ok(send("GET", "/api/support/console/" + id + "/patients?q=" + URLEncoder.encode(name, StandardCharsets.UTF_8), OLGA, null)).body();
        assertThat(found.size()).as(found.toString()).isEqualTo(1);
        assertThat(found.get(0).get("fullName").asString()).isEqualTo(name);
        assertThat(found.get(0).get("ageYears").asInt()).isBetween(32, 33);
        assertThat(found.get(0).has("phone")).isFalse();                                  // demographics only: no phone, no address
        var seen = ok(send("GET", "/api/support/grants/" + id + "/activity", OWNER, null)).body();
        assertThat(seen.get(0).get("action").asString()).isEqualTo("support.viewed_patients");
        assertThat(seen.get(0).get("details").get("query").asString()).isEqualTo(name);   // the owner sees what was searched

        // one hour later the access has ended by itself
        clock.advance(Duration.ofMinutes(61));
        refused(send("GET", "/api/support/console/" + id + "/overview", OLGA, null), 403, "support-ended");
        assertThat(ok(send("GET", "/api/support/console/sessions", OLGA, null)).body().size()).isZero();
        assertThat(ok(send("GET", "/api/support/grants", OWNER, null)).body().get(0).get("state").asString()).isEqualTo("ENDED");
    }

    @Test void theAppRoleCannotWidenOrDeleteAGrant() {
        Throwable e = org.assertj.core.api.Assertions.catchThrowable(() -> tx.executeWithoutResult(s -> {
            jdbc.sql("SELECT set_config('app.tenant_id', ?, true)").param(TestData.TENANT_A.toString()).query(String.class).single();
            jdbc.sql("UPDATE support_grant SET ends_at = ends_at + interval '30 days'").update();
        }));
        assertThat(e).isNotNull();
        assertThat(e).rootCause().hasMessageContaining("permission denied");
        Throwable d = org.assertj.core.api.Assertions.catchThrowable(() -> tx.executeWithoutResult(s -> {
            jdbc.sql("SELECT set_config('app.tenant_id', ?, true)").param(TestData.TENANT_A.toString()).query(String.class).single();
            jdbc.sql("DELETE FROM support_grant").update();
        }));
        assertThat(d).rootCause().hasMessageContaining("permission denied");
    }
}
