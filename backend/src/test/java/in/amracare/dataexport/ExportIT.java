package in.amracare.dataexport;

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
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DEV-049, EC-69: "Bulk export of patient data → owner role only, reason required, watermark, alert to owner"
 * (handbook 9af).
 */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class ExportIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired TestClock.Settable clock;
    @Autowired NumberSeries numbers;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcClient jdbc;
    final HttpClient http = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    static final String A = TestData.FACILITY_A.toString();
    static final String OWNER = "omkar.owner";
    /** Letters only (patient names), random enough not to meet an earlier run's. */
    final String run = new Random().ints(8, 'a', 'z' + 1).collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString();

    @BeforeEach void setUp() {
        TestData.ensureSeeded();
        for (var s : Map.of("mrn", "TA1", "mrn-temp", "TT1").entrySet()) {
            try { numbers.configure(TestData.TENANT_A, TestData.FACILITY_A, s.getKey(), s.getValue()); }
            catch (UserError e) { if (!e.code().equals("series-exists")) throw e; }
        }
        // a day of its own far ahead, so the 3-a-day limit never meets another run's exports
        clock.set(Instant.now().plus(Duration.ofDays(1000 + new Random().nextInt(200_000))));
        // each test starts with no alert mobile set (the owner role may delete; the app role may not)
        var owner = JdbcClient.create(new DriverManagerDataSource(DatabaseIT.jdbcUrl(), "amracare_owner", "amracare"));
        owner.sql("ALTER TABLE export_setting NO FORCE ROW LEVEL SECURITY").update();
        owner.sql("DELETE FROM export_setting WHERE tenant_id = ?").param(TestData.TENANT_A).update();
        owner.sql("ALTER TABLE export_setting FORCE ROW LEVEL SECURITY").update();
    }
    @AfterEach void tearDown() { clock.reset(); }

    record Res(int status, JsonNode body, String raw, HttpHeaders headers) {}
    Res send(String method, String path, String token, Object body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "application/json").header("X-Facility-Id", A);
        if (token != null) b.header("Authorization", "Bearer " + token);
        if (!method.equals("GET")) b.header("Idempotency-Key", "k-" + UUID.randomUUID());
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        var r = http.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        boolean isJson = r.headers().firstValue("Content-Type").orElse("").contains("json");
        return new Res(r.statusCode(), isJson && !r.body().isBlank() ? json.readTree(r.body()) : null, r.body(), r.headers());
    }
    Res ok(Res r) { assertThat(r.status()).as(r.raw()).isBetween(200, 201); return r; }
    Res refused(Res r, int status, String code) {
        assertThat(r.status()).as(r.raw()).isEqualTo(status);
        if (code != null) assertThat(r.raw()).contains(code);
        return r;
    }
    String patient(String name, String phone) throws Exception {
        var body = new LinkedHashMap<String, Object>(Map.of("fullName", name, "sex", "FEMALE", "ageYears", 41, "confirmedNew", true));
        if (phone != null) body.put("phone", phone);
        return ok(send("POST", "/api/patients", "rita.reception", body)).body().get("number").asString();
    }
    Map<String, Object> exportOf(String reason, boolean contact) {
        return Map.of("kind", "PATIENTS", "withContact", contact, "reason", reason);
    }
    /** The alert messages a number has had, newest first: template and parameters. */
    List<Map<String, String>> alerts(String phone) {
        return tx.execute(s -> {
            jdbc.sql("SELECT set_config('app.tenant_id', ?, true)").param(TestData.TENANT_A.toString()).query(String.class).single();
            return jdbc.sql("SELECT template_code, category, params::text FROM notification_message WHERE phone = ? AND template_code LIKE 'security.%' ORDER BY created_at DESC")
                .param(phone).query((rs, n) -> {
                    Map<String, String> m = new LinkedHashMap<>();
                    m.put("template", rs.getString(1)); m.put("category", rs.getString(2));
                    json.readTree(rs.getString(3)).properties().forEach(e -> m.put(e.getKey(), e.getValue().asString()));
                    return m;
                }).list();
        });
    }
    /** One export from the list (other tests' exports may be at later test days). */
    JsonNode byId(String id) throws Exception {
        for (JsonNode e : ok(send("GET", "/api/exports", OWNER, null)).body()) if (e.get("id").asString().equals(id)) return e;
        throw new AssertionError("export " + id + " not listed");
    }
    static String phone(int i) { return "+9198765" + String.format("%05d", (System.nanoTime() / 1000 + i) % 100000); }

    @Test void onlyOwnersWithAReasonAndTheAlertGoesOutBeforeTheFile() throws Exception {
        // owners only: not admins, not reception
        refused(send("GET", "/api/exports/settings", "ajay.admin", null), 403, "DATA_EXPORT");
        refused(send("POST", "/api/exports", "ajay.admin", exportOf("Moving to a new system", false)), 403, "DATA_EXPORT");
        refused(send("POST", "/api/exports", "rita.reception", exportOf("Moving to a new system", false)), 403, "DATA_EXPORT");

        // no export until the alert mobile is set
        assertThat(ok(send("GET", "/api/exports/settings", OWNER, null)).body().get("configured").asBoolean()).isFalse();
        refused(send("POST", "/api/exports", OWNER, exportOf("Moving to a new system", false)), 422, "export-alert-missing");
        refused(send("PUT", "/api/exports/settings", OWNER, Map.of("alertName", "Dr Omkar", "alertPhone", "12345", "alertLang", "en")), 422, "bad-phone");
        String mobile = phone(1);
        var set = ok(send("PUT", "/api/exports/settings", OWNER, Map.of("alertName", "Dr Omkar", "alertPhone", mobile.substring(3), "alertLang", "en"))).body();
        assertThat(set.get("alertPhone").asString()).isEqualTo(mobile);
        assertThat(alerts(mobile)).isEmpty();                                           // setting it the first time alerts no one

        // a reason is required
        refused(send("POST", "/api/exports", OWNER, exportOf("   ", false)), 400, "reason");
        refused(send("POST", "/api/exports", OWNER, exportOf("because   ", false)), 422, "export-reason");
        refused(send("POST", "/api/exports", OWNER, Map.of("kind", "PATIENTS", "withContact", false, "branchId", TestData.FACILITY_A2.toString(),
            "reason", "Second branch only please")), 403, "export-branch");             // a branch the owner does not work at

        String withPhone = "Exportwith " + run, plain = "Exportplain " + run;
        String n1 = patient(withPhone, "98220" + String.format("%05d", new Random().nextInt(100000)));
        String n2 = patient(plain, null);

        var made = ok(send("POST", "/api/exports", OWNER, exportOf("Moving to the new\nlab system", true))).body();
        String id = made.get("id").asString(), ref = made.get("ref").asString();
        assertThat(ref).matches("[A-Z2-9]{8}");
        assertThat(made.get("state").asString()).isEqualTo("READY");
        assertThat(made.get("reason").asString()).isEqualTo("Moving to the new lab system");
        assertThat(made.get("alertPhoneEnd").asString()).isEqualTo(mobile.substring(9));
        assertThat(Duration.between(Instant.parse(made.get("createdAt").asString()), Instant.parse(made.get("expiresAt").asString()))).isEqualTo(Duration.ofMinutes(15));

        // the owner's alert is already queued, as a required message (WhatsApp then SMS, also after STOP)
        var alert = alerts(mobile).get(0);
        assertThat(alert).containsEntry("template", "security.bulk_export").containsEntry("category", "required")
            .containsEntry("hospital", "Hospital A").containsEntry("who", "Test omkar").containsEntry("ref", ref)
            .containsEntry("what", "all branches, with mobile numbers");

        // another owner cannot take the file
        refused(send("GET", "/api/exports/" + id + "/file", "olive.owner", null), 403, "export-not-yours");

        var file = send("GET", "/api/exports/" + id + "/file", OWNER, null);
        assertThat(file.status()).as(file.raw()).isEqualTo(200);
        assertThat(file.headers().firstValue("Content-Type").orElse("")).startsWith("text/csv");
        assertThat(file.headers().firstValue("Content-Disposition").orElse("")).contains("amracare-patients-" + ref + ".csv");
        assertThat(file.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        String[] lines = file.raw().split("\r\n");
        // the watermark: who, when, why and the reference on top
        assertThat(lines[0]).startsWith("\uFEFF# CONFIDENTIAL patient data of Hospital A.");
        assertThat(lines[1]).startsWith("# Exported by Test omkar on ").endsWith("IST. Reason: Moving to the new lab system");
        assertThat(lines[2]).contains("Export " + ref);
        assertThat(lines[3]).isEqualTo("\"patient_number\",\"full_name\",\"sex\",\"birth_date\",\"birth_date_estimated\",\"age_years\",\"preferred_language\",\"registered_on\",\"registered_branch\",\"mobile\",\"mobile_belongs_to\",\"locality\",\"export_ref\"");
        // ... and on every row, numbered
        for (int i = 4; i < lines.length; i++) assertThat(lines[i]).endsWith(",\"" + ref + "-" + (i - 3) + "\"");
        String row1 = Arrays.stream(lines).filter(l -> l.contains(withPhone)).findFirst().orElseThrow();
        assertThat(row1).startsWith("\"" + n1 + "\",").contains("\"FEMALE\"").contains("\"'+9198220");    // the mobile, made safe
        String row2 = Arrays.stream(lines).filter(l -> l.contains(run) && l.startsWith("\"" + n2 + "\"")).findFirst().orElseThrow();
        assertThat(row2).contains("\"" + plain + "\"");
        assertThat(file.raw()).doesNotContain("allergies").doesNotContain("abha");

        // recorded: rows, hash; downloaded once only
        var listed = byId(id);
        assertThat(listed.get("state").asString()).isEqualTo("DOWNLOADED");
        assertThat(listed.get("rowCount").asInt()).isEqualTo(lines.length - 4);
        assertThat(listed.get("fileSha256").asString()).isEqualTo(Exports.sha256(file.raw().getBytes(StandardCharsets.UTF_8)));
        refused(send("GET", "/api/exports/" + id + "/file", OWNER, null), 403, "export-downloaded");

        // the hospital's audit log has both steps with the reason
        String actions = tx.execute(s -> {
            jdbc.sql("SELECT set_config('app.tenant_id', ?, true)").param(TestData.TENANT_A.toString()).query(String.class).single();
            return jdbc.sql("SELECT string_agg(action || ':' || coalesce(details->>'reason', details->>'rows'), ' ' ORDER BY occurred_at) FROM audit_event WHERE entity_id = ?::uuid")
                .param(id).query(String.class).single();
        });
        assertThat(actions).isEqualTo("data_export.requested:Moving to the new lab system data_export.downloaded:" + (lines.length - 4));
    }

    @Test void filesExpireAreLimitedAndAMovedAlertTellsBothNumbers() throws Exception {
        String first = phone(2), second = phone(3);
        ok(send("PUT", "/api/exports/settings", OWNER, Map.of("alertName", "Dr Omkar", "alertPhone", first, "alertLang", "mr")));
        // moving the alerts tells the old number and the new one
        ok(send("PUT", "/api/exports/settings", OWNER, Map.of("alertName", "Dr Omkar", "alertPhone", second, "alertLang", "mr")));
        for (String p : List.of(first, second))
            assertThat(alerts(p).get(0)).containsEntry("template", "security.export_alert_changed").containsEntry("phoneEnd", second.substring(9));

        // only patients of one branch, without contact details; the alert says so in Marathi
        var one = ok(send("POST", "/api/exports", OWNER, Map.of("kind", "PATIENTS", "withContact", false, "branchId", A,
            "reason", "Audit of Main branch files"))).body();
        assertThat(one.get("branchName").asString()).isEqualTo("Main");
        assertThat(alerts(second)).anySatisfy(m -> assertThat(m).containsEntry("template", "security.bulk_export").containsEntry("what", "Main")
            .containsEntry("ref", one.get("ref").asString()));
        // 16 minutes later the file is gone
        clock.advance(Duration.ofMinutes(16));
        refused(send("GET", "/api/exports/" + one.get("id").asString() + "/file", OWNER, null), 403, "export-expired");
        assertThat(byId(one.get("id").asString()).get("state").asString()).isEqualTo("EXPIRED");

        // at most 3 in 24 hours
        ok(send("POST", "/api/exports", OWNER, exportOf("Second export today", false)));
        var third = ok(send("POST", "/api/exports", OWNER, exportOf("Third export today", false))).body();
        refused(send("POST", "/api/exports", OWNER, exportOf("Fourth export today", false)), 422, "export-limit");
        // the file of one branch has no mobile column and only that branch's patients
        var file = send("GET", "/api/exports/" + third.get("id").asString() + "/file", OWNER, null);
        assertThat(file.raw().split("\r\n")[3]).doesNotContain("mobile").endsWith("\"registered_branch\",\"export_ref\"");
        clock.advance(Duration.ofHours(24));
        ok(send("POST", "/api/exports", OWNER, exportOf("Next day, allowed again", false)));
    }

    @Test void theAppRoleCannotChangeOrDeleteAnExport() {
        for (String sql : List.of("UPDATE data_export SET reason = 'nothing to see'", "UPDATE data_export SET alert_phone = '+919999999999'",
                                  "UPDATE data_export SET expires_at = expires_at + interval '1 day'", "DELETE FROM data_export", "DELETE FROM export_setting")) {
            Throwable e = org.assertj.core.api.Assertions.catchThrowable(() -> tx.executeWithoutResult(s -> {
                jdbc.sql("SELECT set_config('app.tenant_id', ?, true)").param(TestData.TENANT_A.toString()).query(String.class).single();
                jdbc.sql(sql).update();
            }));
            assertThat(e).as(sql).isNotNull();
            assertThat(e).as(sql).rootCause().hasMessageContaining("permission denied");
        }
    }
}
