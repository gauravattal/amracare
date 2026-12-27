package in.amracare.payroll;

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

/** DEV-079 done-when: EC-53 passes (handbook 9bd) — a joiner and a leaver mid-month are paid for their days; PF, ESI,
 *  professional tax and TDS as calculated by hand; approved payslips go to each person on WhatsApp. */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class PayrollIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired TestClock.Settable clock;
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
    static String id(JsonNode n) { return n.get("id").asString(); }

    /** A staff row for a test user; their token is "<user>.nurse". */
    String staff(String user, String name) {
        String id = UUID.randomUUID().toString();
        app.sql("""
                INSERT INTO staff_member (id, tenant_id, user_id, username, full_name, phone, roles, branch_ids, status, created_at, created_by, created_name)
                VALUES (?::uuid, ?, ?, ?, ?, ?, ARRAY['nurse'], ARRAY[?::uuid], 'ACTIVE', now(), 't', 'T')""")
            .params(id, TestData.TENANT_A, user, "rst" + run + "." + user, name, "+9198" + String.format("%08d", Math.abs(user.hashCode()) % 100000000),
                TestData.FACILITY_A.toString()).update();
        return id;
    }
    Map<String, Object> duty(String staff, String day, String shift) { return Map.of("staffId", staff, "dutyDate", day, "shiftId", shift); }
    JsonNode day(String token, String d) throws Exception { return ok(send("GET", "/api/roster?from=" + d + "&to=" + d, token, null)).body(); }
    List<String> who(JsonNode duties, String code) {
        List<String> out = new ArrayList<>();
        for (var d : duties) if (d.get("shiftCode").asString().equals(code)) out.add(d.get("staffName").asString());
        return out;
    }

    JsonNode slip(JsonNode run, String name) {
        for (var p : run.get("payslips")) if (p.get("name").asString().equals(name)) return p;
        throw new AssertionError("no payslip for " + name + ": " + run);
    }

    @Test void ec53JoinersAndLeaversArePaidForTheirDaysAndPayslipsGoOnWhatsApp() throws Exception {
        clock.setIst(LocalDateTime.of(2028, 3, 5, 10, 0));
        String nurse = "neha" + run, doc = "dev" + run;
        String n = staff(nurse, "Neha Gawande " + run), d = staff(doc, "Devendra Tayde " + run);
        String unset = staff("nos" + run, "No Salary " + run);
        assertThat(send("PUT", "/api/payroll/staff/" + n, nurse + ".nurse", Map.of("sex", "FEMALE", "joinedOn", "2028-03-10", "version", 0)).status()).isEqualTo(403);
        ok(send("PUT", "/api/payroll/staff/" + n, "ajay.admin", Map.of("sex", "FEMALE", "joinedOn", "2028-03-10", "version", 0)));
        assertThat(send("PUT", "/api/payroll/staff/" + d, "ajay.admin", Map.of("sex", "MALE", "joinedOn", "2027-06-01", "leftOn", "2027-05-01", "version", 0)).raw()).contains("left-before-joined");
        ok(send("PUT", "/api/payroll/staff/" + d, "ajay.admin", Map.of("sex", "MALE", "joinedOn", "2027-06-01", "leftOn", "2028-03-15", "pan", "ABCDE1234F", "version", 0)));
        ok(send("POST", "/api/payroll/staff/" + n + "/salaries", "ajay.admin", Map.of("from", "2028-03", "basic", "12000", "hra", "4800", "other", "1200")));
        assertThat(send("POST", "/api/payroll/staff/" + n + "/salaries", "ajay.admin", Map.of("from", "2028-03", "basic", "13000", "hra", "0", "other", "0")).raw()).contains("salary-exists");
        ok(send("POST", "/api/payroll/staff/" + d + "/salaries", "ajay.admin", Map.of("from", "2028-01", "basic", "90000", "hra", "45000", "other", "15000")));
        var set = ok(send("GET", "/api/payroll/settings", "ajay.admin", null)).body();
        assertThat(set.get("proration").asString()).isEqualTo("CALENDAR");

        // March: Neha joins on the 10th (22 of 31 days); Devendra leaves on the 15th (15 of 31)
        clock.setIst(LocalDateTime.of(2028, 4, 1, 10, 0));
        assertThat(send("POST", "/api/payroll/runs", "ajay.admin", Map.of("month", "2028-05")).raw()).contains("month-future");
        var march = ok(send("POST", "/api/payroll/runs", "ajay.admin", Map.of("month", "2028-03"))).body();
        assertThat(march.get("status").asString()).isEqualTo("DRAFT");
        assertThat(march.get("skipped").findValuesAsString("")).isEmpty();
        boolean skipped = false;
        for (var s : march.get("skipped")) if (s.asString().equals("No Salary " + run)) skipped = true;
        assertThat(skipped).isTrue();
        var neha = slip(march, "Neha Gawande " + run);
        assertThat(neha.get("payableDays").asInt()).isEqualTo(22);
        assertThat(neha.get("gross").asString()).isEqualTo("12774.19");
        assertThat(neha.get("pf").asString()).isEqualTo("1022.00");
        assertThat(neha.get("esi").asString()).isEqualTo("96.00");
        assertThat(neha.get("pt").asString()).isEqualTo("0.00");
        assertThat(neha.get("tds").asString()).isEqualTo("0.00");
        assertThat(neha.get("net").asString()).isEqualTo("11656.19");
        var dev = slip(march, "Devendra Tayde " + run);
        assertThat(dev.get("payableDays").asInt()).isEqualTo(15);
        assertThat(dev.get("basic").asString()).isEqualTo("43548.39");      // 90,000 × 15 / 31
        assertThat(dev.get("gross").asString()).isEqualTo("72580.64");      // 43,548.39 + 21,774.19 + 7,258.06 (each part rounded)
        assertThat(dev.get("pf").asString()).isEqualTo("1800.00");          // on the ₹15,000 ceiling
        assertThat(dev.get("esi").asString()).isEqualTo("0.00");
        assertThat(dev.get("pt").asString()).isEqualTo("200.00");
        assertThat(dev.get("tds").asString()).isEqualTo("12567.00");        // on the full monthly salary, a twelfth of the year's
        assertThat(send("POST", "/api/payroll/runs", "ajay.admin", Map.of("month", "2028-03")).raw()).contains("run-exists");

        // the admin prepares; only the owner approves; then each payslip goes on WhatsApp, once
        assertThat(send("POST", "/api/payroll/runs/" + id(march) + "/approve", "ajay.admin", null).status()).isEqualTo(403);
        long before = app.sql("SELECT count(*) FROM notification_message WHERE template_code = 'payroll.payslip'").query(Long.class).single();
        var approved = ok(send("POST", "/api/payroll/runs/" + id(march) + "/approve", "omkar.owner", null)).body();
        assertThat(approved.get("status").asString()).isEqualTo("APPROVED");
        assertThat(app.sql("SELECT count(*) FROM notification_message WHERE template_code = 'payroll.payslip'").query(Long.class).single()).isEqualTo(before + 2);
        assertThat(app.sql("SELECT params::text FROM notification_message WHERE template_code = 'payroll.payslip' AND dedup_key = ?")
            .param("payslip:" + id(neha)).query(String.class).single()).contains("March 2028").contains("11656.19");
        assertThat(send("POST", "/api/payroll/runs/" + id(march) + "/discard", "omkar.owner", null).raw()).contains("run-decided");
        assertThat(send("POST", "/api/payroll/staff/" + n + "/salaries", "ajay.admin", Map.of("from", "2028-03", "basic", "15000", "hra", "0", "other", "0")).raw()).contains("month-paid");

        // Neha sees her own payslip, nobody else's
        var mine = ok(send("GET", "/api/payslips/mine", nurse + ".nurse", null)).body();
        assertThat(mine).hasSize(1);
        assertThat(mine.get(0).get("net").asString()).isEqualTo("11656.19");

        // April as 30-day months: a draft discarded, then prepared again
        var s2 = ok(send("PUT", "/api/payroll/settings", "omkar.owner", Map.of("proration", "FIXED_30", "pf", true, "esi", true, "pt", true, "tds", true,
            "version", set.get("version").asInt()))).body();
        clock.setIst(LocalDateTime.of(2028, 5, 1, 10, 0));
        var april = ok(send("POST", "/api/payroll/runs", "ajay.admin", Map.of("month", "2028-04"))).body();
        assertThat(slip(april, "Neha Gawande " + run).get("payableDays").asInt()).isEqualTo(30);
        assertThat(slip(april, "Neha Gawande " + run).get("gross").asString()).isEqualTo("18000.00");
        assertThat(april.get("payslips").findValuesAsString("name")).doesNotContain("Devendra Tayde " + run);   // left in March
        ok(send("POST", "/api/payroll/runs/" + id(april) + "/discard", "omkar.owner", null));
        ok(send("POST", "/api/payroll/runs", "ajay.admin", Map.of("month", "2028-04")));
        ok(send("PUT", "/api/payroll/settings", "omkar.owner", Map.of("proration", "CALENDAR", "pf", true, "esi", true, "pt", true, "tds", true, "version", s2.get("version").asInt())));

        assertThat(catchThrowable(() -> app.sql("UPDATE payslip SET net_paise = 0").update())).isNotNull();
        assertThat(catchThrowable(() -> app.sql("DELETE FROM payslip").update())).isNotNull();
        assertThat(catchThrowable(() -> app.sql("UPDATE salary_structure SET basic_paise = 1").update())).isNotNull();
    }
}
