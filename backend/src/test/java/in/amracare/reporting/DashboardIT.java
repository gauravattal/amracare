package in.amracare.reporting;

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
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DEV-044 done-when: the dashboard's numbers match a reference SQL report (src/test/resources/reporting), written
 * independently of the refresh. Real activity through the APIs across an Indian midnight, then every day, the totals,
 * the period before, the doctors and the dues and advances are compared, for one branch and for all branches, over a
 * few days and over a whole year of whatever the other tests left in the database.
 */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class DashboardIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired TestClock.Settable clock;
    @Autowired in.amracare.numbering.NumberSeries numbers;
    @Autowired DashboardRefresher refresher;
    final HttpClient http = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    static final String A = TestData.FACILITY_A.toString();
    static JdbcClient app;
    static int phone = 0;
    final String run = UUID.randomUUID().toString().substring(0, 6).toUpperCase(Locale.ROOT);
    // a day of its own each run (between 2029 and 2033), so earlier runs on the same database never share it
    static final LocalDate D1 = LocalDate.of(2029, 1, 1).plusDays(new Random().nextInt(1500)), D2 = D1.plusDays(1);

    @BeforeEach void setUp() {
        TestData.ensureSeeded();
        for (var s : Map.of("mrn", "TA1", "mrn-temp", "TT1").entrySet()) {
            try { numbers.configure(TestData.TENANT_A, TestData.FACILITY_A, s.getKey(), s.getValue()); }
            catch (in.amracare.shared.UserError e) { if (!e.code().equals("series-exists")) throw e; }
        }
        clock.setIst(D1.atTime(9, 0));
        if (app == null) app = JdbcClient.create(new SingleConnectionDataSource(DatabaseIT.jdbcUrl(), "amracare_app", "amracare", true));
        scope(TestData.TENANT_A);
    }
    @AfterEach void tearDown() { clock.reset(); }
    static void scope(UUID tenant) { app.sql("SELECT set_config('app.tenant_id', ?, false)").param(tenant.toString()).query(String.class).single(); }

    record Res(int status, JsonNode body, String raw) {}
    Res send(String method, String path, String token, Object body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "application/json").header("X-Facility-Id", A);
        if (token != null) b.header("Authorization", "Bearer " + token);
        if (!method.equals("GET") && token != null) b.header("Idempotency-Key", "k-" + UUID.randomUUID());
        String s = body == null ? null : json.writeValueAsString(body);
        b.method(method, s == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(s));
        var r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        boolean isJson = r.headers().firstValue("Content-Type").orElse("").contains("json");
        return new Res(r.statusCode(), isJson && !r.body().isBlank() ? json.readTree(r.body()) : null, r.body());
    }
    Res ok(Res r) { assertThat(r.status()).as(r.raw()).isBetween(200, 204); return r; }
    static String id(JsonNode n) { return n.get("id").asString(); }

    String patient() throws Exception {
        return id(ok(send("POST", "/api/patients", "rita.reception", Map.of("fullName", "Dash Patient " + run, "sex", "MALE", "ageYears", 50,
            "phone", "98061" + String.format("%05d", (System.nanoTime() / 1000 + ++phone) % 100000), "confirmedNew", true))).body());
    }
    JsonNode finalBill(String p, boolean copies) throws Exception {
        ok(send("POST", "/api/charge-items/starter", "ajay.admin", null));
        Map<String, String> c = new HashMap<>();
        for (var x : ok(send("GET", "/api/charge-items", "bina.billing", null)).body()) c.put(x.get("code").asString(), id(x));
        var b = ok(send("POST", "/api/bills", "bina.billing", Map.of("patientId", p))).body();
        b = ok(send("POST", "/api/bills/" + id(b) + "/charges", "bina.billing", Map.of("chargeItemId", c.get("OPD-CONSULT"), "qty", 1, "version", b.get("version").asInt()))).body();
        if (copies) b = ok(send("POST", "/api/bills/" + id(b) + "/charges", "bina.billing", Map.of("chargeItemId", c.get("OTH-COPY"), "qty", 7, "version", b.get("version").asInt()))).body();
        return ok(send("POST", "/api/bills/" + id(b) + "/finalise", "bina.billing", Map.of("version", b.get("version").asInt()))).body();
    }
    void token(String doctor, String patient, UUID facility, LocalDate day, int number, String status) {
        app.sql("""
                INSERT INTO queue_token (id, tenant_id, facility_id, doctor_id, session_key, session_date, number, patient_id, kind, status, sort_key, issued_at, issued_by, cancel_reason)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'WALK_IN', ?, ?, ?, 'test', CASE WHEN ? = 'CANCELLED' THEN 'Went home' END)""")
            .params(UUID.randomUUID(), TestData.TENANT_A, facility, UUID.fromString(doctor), "T:" + run + ":" + day, day, number, UUID.fromString(patient), status,
                day.toEpochDay() * 86400 + number, Timestamp.from(day.atTime(10, 0).atZone(ZoneId.of("Asia/Kolkata")).toInstant()), status).update();
    }

    @Test void theDashboardMatchesTheReferenceReport() throws Exception {
        String doctor = id(ok(send("POST", "/api/doctors", "ajay.admin", Map.of("fullName", "Dr. Dash " + run, "specialty", "General Medicine"))).body());
        String p1 = patient(), p2 = patient(), p3 = patient();

        clock.setIst(D1.atTime(23, 50));                     // day 1, ten to midnight
        String b1 = id(finalBill(p1, true));                 // ₹370
        ok(send("POST", "/api/bills/" + b1 + "/payments/cash", "rita.reception", Map.of("amount", "200")));
        ok(send("POST", "/api/bills/" + b1 + "/payments/card", "rita.reception", Map.of("amount", "170", "cardReference", "AP" + run)));

        clock.setIst(D2.atTime(0, 10));                      // day 2, just after midnight
        var bill2 = finalBill(p2, false);                    // ₹300
        String b2 = id(bill2);
        ok(send("POST", "/api/bills/" + b2 + "/payments/cash", "rita.reception", Map.of("amount", "300")));
        var cn = ok(send("POST", "/api/bills/" + b1 + "/credit-notes", "bina.billing", Map.of("amount", "37", "reason", "Senior citizen"))).body();
        ok(send("POST", "/api/bill-credit-notes/" + id(cn) + "/approve", "omkar.owner", Map.of()));
        ok(send("POST", "/api/bills/" + b2 + "/cancel", "ajay.admin", Map.of("reason", "Wrong patient", "version", bill2.get("version").asInt())));
        ok(send("POST", "/api/patients/" + p2 + "/refunds", "ajay.admin", Map.of("amount", "300", "reason", "Bill cancelled", "billId", b2)));
        finalBill(p3, false);                                // ₹300 left unpaid: a due
        ok(send("POST", "/api/patients/" + p1 + "/advances/cash", "rita.reception", Map.of("amount", "500")));

        token(doctor, p1, TestData.FACILITY_A, D1, 1, "DONE");
        token(doctor, p2, TestData.FACILITY_A, D1, 2, "NO_SHOW");
        token(doctor, p3, TestData.FACILITY_A, D1, 3, "CANCELLED");
        token(doctor, p1, TestData.FACILITY_A2, D2, 1, "WAITING");
        token(doctor, p2, TestData.FACILITY_A2, D2, 2, "MOVED");
        token(doctor, p3, TestData.FACILITY_A2, D2, 3, "DONE");

        assertThat(refresher.refresh(TestData.TENANT_A, true)).isTrue();

        // what this test did, as the owner sees it at branch A
        var d = ok(send("GET", "/api/dashboard?from=" + D1 + "&to=" + D2, "omkar.owner", null)).body();
        var day1 = d.get("days").get(0).get("figures");
        var day2 = d.get("days").get(1).get("figures");
        assertThat(day1.get("bills").asInt()).isGreaterThanOrEqualTo(1);
        assertThat(day1.get("billed").asString()).isEqualTo("370.00");
        assertThat(day1.get("cash").asString()).isEqualTo("200.00");
        assertThat(day1.get("card").asString()).isEqualTo("170.00");
        assertThat(day1.get("collected").asString()).isEqualTo("370.00");
        assertThat(day1.get("tokens").asInt()).isEqualTo(2);        // the cancelled token does not count
        assertThat(day1.get("seen").asInt()).isEqualTo(1);
        assertThat(day1.get("noShow").asInt()).isEqualTo(1);
        assertThat(day2.get("billed").asString()).isEqualTo("600.00");
        assertThat(day2.get("discounts").asString()).isEqualTo("37.00");
        assertThat(day2.get("cancelled").asString()).isEqualTo("300.00");
        assertThat(day2.get("netBilled").asString()).isEqualTo("263.00");
        assertThat(day2.get("cash").asString()).isEqualTo("800.00");   // ₹300 on the bill and a ₹500 advance
        assertThat(day2.get("refunds").asString()).isEqualTo("300.00");
        assertThat(day2.get("netCollected").asString()).isEqualTo("500.00");
        assertThat(day2.get("tokens").asInt()).isZero();                // those were at the other branch
        assertThat(d.get("totals").get("billed").asString()).isEqualTo("970.00");
        assertThat(d.get("branches").size()).isEqualTo(1);
        assertThat(d.get("doctors").get(0).get("name").asString()).isEqualTo("Dr. Dash " + run);

        // across both branches
        var both = ok(send("GET", "/api/dashboard?allBranches=true&from=" + D1 + "&to=" + D2, "two-omkar.owner", null)).body();
        assertThat(both.get("branches").size()).isEqualTo(2);
        assertThat(both.get("days").get(1).get("figures").get("tokens").asInt()).isEqualTo(2);   // waiting and done; the moved one does not count
        assertThat(both.get("days").get(1).get("figures").get("seen").asInt()).isEqualTo(1);

        // every figure against the reference report: small and year-long periods, one branch and both
        LocalDate yearFrom = D2.minusDays(365);
        compare("omkar.owner", false, List.of(TestData.FACILITY_A), D1, D2);
        compare("two-omkar.owner", true, List.of(TestData.FACILITY_A, TestData.FACILITY_A2), D1, D2);
        compare("omkar.owner", false, List.of(TestData.FACILITY_A), yearFrom, D2);
        compare("two-omkar.owner", true, List.of(TestData.FACILITY_A, TestData.FACILITY_A2), yearFrom, D2);
        // DEV-097: the owner compares the branches on one screen; each branch's figures against the reference report
        branches("two-omkar.owner", List.of(TestData.FACILITY_A, TestData.FACILITY_A2), D1, D2);
        branches("two-omkar.owner", List.of(TestData.FACILITY_A, TestData.FACILITY_A2), yearFrom, D2);
        var single = ok(send("GET", "/api/dashboard/branches?from=" + D1 + "&to=" + D2, "omkar.owner", null)).body();
        assertThat(single.get("branches").size()).as("only the branches the person has").isEqualTo(1);
        assertThat(send("GET", "/api/dashboard/branches", "rita.reception", null).status()).isEqualTo(403);
        // a period with nothing in it still answers, all zeros
        var empty = ok(send("GET", "/api/dashboard?from=2030-01-01&to=2030-01-03", "omkar.owner", null)).body();
        assertThat(empty.get("days").size()).isEqualTo(3);
        assertThat(empty.get("totals").get("billed").asString()).isEqualTo("0.00");
    }

    /** The API's figures for the period (and the period before) against the reference SQL, day by day. */
    void compare(String who, boolean all, List<UUID> branches, LocalDate from, LocalDate to) throws Exception {
        var d = ok(send("GET", "/api/dashboard?allBranches=" + all + "&from=" + from + "&to=" + to, who, null)).body();
        String ids = Dashboard.array(branches);
        var ref = reference(ids, from, to);
        assertThat(d.get("days").size()).isEqualTo(ref.size());
        Map<String, Long> sum = new LinkedHashMap<>();
        for (int i = 0; i < ref.size(); i++) {
            var row = ref.get(i);
            var api = d.get("days").get(i);
            assertThat(api.get("date").asString()).isEqualTo(row.get("day").toString());
            assertFigures(api.get("figures"), row, "day " + row.get("day"));
            row.forEach((k, v) -> { if (v instanceof Number n) sum.merge(k, n.longValue(), Long::sum); });
        }
        assertFigures(d.get("totals"), new HashMap<>(sum), "totals");
        long len = java.time.temporal.ChronoUnit.DAYS.between(from, to) + 1;
        Map<String, Long> prev = new LinkedHashMap<>();
        for (var row : reference(ids, from.minusDays(len), from.minusDays(1)))
            row.forEach((k, v) -> { if (v instanceof Number n) prev.merge(k, n.longValue(), Long::sum); });
        assertFigures(d.get("previous"), new HashMap<>(prev), "previous period");

        var docs = app.sql(sql("dashboard_reference_doctors.sql")).param("ids", ids).param("from", from).param("to", to)
            .query((rs, n) -> rs.getObject(1) + ":" + rs.getLong(3) + ":" + rs.getLong(4) + ":" + rs.getLong(5)).list();
        List<String> apiDocs = new ArrayList<>();
        for (var x : d.get("doctors")) apiDocs.add(x.get("doctorId").asString() + ":" + x.get("tokens").asLong() + ":" + x.get("seen").asLong() + ":" + x.get("noShow").asLong());
        assertThat(apiDocs).as("doctors").containsExactlyInAnyOrderElementsOf(docs);

        var st = app.sql(sql("dashboard_reference_standing.sql")).param("ids", ids).query((rs, n) -> new long[]{rs.getLong(1), rs.getLong(2), rs.getLong(3)}).single();
        assertThat(d.get("standing").get("dues").asString()).as("dues").isEqualTo(Dashboard.rupees(st[0]));
        assertThat(d.get("standing").get("duesBills").asLong()).as("dues bills").isEqualTo(st[1]);
        assertThat(d.get("standing").get("advances").asString()).as("advances").isEqualTo(Dashboard.rupees(st[2]));
    }

    /** DEV-097: each branch row (period, period before, dues and advances) and the sum against the reference SQL. */
    void branches(String who, List<UUID> ids, LocalDate from, LocalDate to) throws Exception {
        var b = ok(send("GET", "/api/dashboard/branches?from=" + from + "&to=" + to, who, null)).body();
        assertThat(b.get("branches").size()).isEqualTo(ids.size());
        long len = java.time.temporal.ChronoUnit.DAYS.between(from, to) + 1;
        for (var row : b.get("branches")) {
            UUID id = UUID.fromString(row.get("branch").get("id").asString());
            assertThat(ids).contains(id);
            String one = Dashboard.array(List.of(id));
            assertFigures(row.get("totals"), sum(reference(one, from, to)), "branch " + id);
            assertFigures(row.get("previous"), sum(reference(one, from.minusDays(len), from.minusDays(1))), "branch " + id + " before");
            var st = app.sql(sql("dashboard_reference_standing.sql")).param("ids", one).query((rs, n) -> new long[]{rs.getLong(1), rs.getLong(2), rs.getLong(3)}).single();
            assertThat(row.get("standing").get("dues").asString()).isEqualTo(Dashboard.rupees(st[0]));
            assertThat(row.get("standing").get("advances").asString()).isEqualTo(Dashboard.rupees(st[2]));
        }
        assertFigures(b.get("totals"), sum(reference(Dashboard.array(ids), from, to)), "all branches");
    }
    static Map<String, Object> sum(List<Map<String, Object>> rows) {
        Map<String, Object> out = new HashMap<>();
        for (var row : rows) row.forEach((k, v) -> { if (v instanceof Number n) out.merge(k, n.longValue(), (a, c) -> (Long) a + (Long) c); });
        return out;
    }

    List<Map<String, Object>> reference(String ids, LocalDate from, LocalDate to) throws Exception {
        return app.sql(sql("dashboard_reference_days.sql")).param("ids", ids).param("from", from).param("to", to).query().listOfRows();
    }

    static void assertFigures(JsonNode f, Map<String, Object> r, String what) {
        assertThat(f.get("newPatients").asLong()).as(what + " new patients").isEqualTo(n(r, "new_patients"));
        assertThat(f.get("tokens").asLong()).as(what + " tokens").isEqualTo(n(r, "tokens"));
        assertThat(f.get("seen").asLong()).as(what + " seen").isEqualTo(n(r, "seen"));
        assertThat(f.get("noShow").asLong()).as(what + " no-show").isEqualTo(n(r, "no_show"));
        assertThat(f.get("consultations").asLong()).as(what + " consultations").isEqualTo(n(r, "consultations"));
        assertThat(f.get("bills").asLong()).as(what + " bills").isEqualTo(n(r, "bills"));
        assertThat(f.get("billed").asString()).as(what + " billed").isEqualTo(Dashboard.rupees(n(r, "billed")));
        assertThat(f.get("pharmacy").asString()).as(what + " pharmacy").isEqualTo(Dashboard.rupees(n(r, "pharmacy")));
        assertThat(f.get("discounts").asString()).as(what + " discounts").isEqualTo(Dashboard.rupees(n(r, "discount")));
        assertThat(f.get("cancelled").asString()).as(what + " cancelled").isEqualTo(Dashboard.rupees(n(r, "cancelled")));
        assertThat(f.get("cash").asString()).as(what + " cash").isEqualTo(Dashboard.rupees(n(r, "cash")));
        assertThat(f.get("upi").asString()).as(what + " UPI").isEqualTo(Dashboard.rupees(n(r, "upi")));
        assertThat(f.get("card").asString()).as(what + " card").isEqualTo(Dashboard.rupees(n(r, "card")));
        assertThat(f.get("refunds").asString()).as(what + " refunds").isEqualTo(Dashboard.rupees(n(r, "refunds")));
        assertThat(f.get("netBilled").asString()).as(what + " net billed")
            .isEqualTo(Dashboard.rupees(n(r, "billed") - n(r, "discount") - n(r, "cancelled")));
        assertThat(f.get("netCollected").asString()).as(what + " net collected")
            .isEqualTo(Dashboard.rupees(n(r, "cash") + n(r, "upi") + n(r, "card") - n(r, "refunds")));
    }
    static long n(Map<String, Object> r, String k) { return r.get(k) instanceof Number x ? x.longValue() : 0; }
    static String sql(String name) throws Exception {
        return new ClassPathResource("reporting/" + name).getContentAsString(StandardCharsets.UTF_8);
    }

    @Test void onlyOwnersAndAdminsSeeIt() throws Exception {
        assertThat(send("GET", "/api/dashboard", "rita.reception", null).status()).isEqualTo(403);
        assertThat(send("GET", "/api/dashboard", "bina.billing", null).status()).isEqualTo(403);
        assertThat(send("GET", "/api/dashboard", "dev.doctor", null).status()).isEqualTo(403);
        assertThat(send("POST", "/api/dashboard/refresh", "rita.reception", null).status()).isEqualTo(403);
        var d = ok(send("GET", "/api/dashboard", "ajay.admin", null)).body();
        assertThat(d.get("days").size()).isEqualTo(30);                     // the last 30 days by default
        assertThat(d.get("to").asString()).isEqualTo(D1.toString());
        assertThat(send("GET", "/api/dashboard?from=" + D1.minusDays(400) + "&to=" + D1, "omkar.owner", null).raw()).contains("dashboard-too-long");
        assertThat(send("GET", "/api/dashboard?from=" + D2 + "&to=" + D1, "omkar.owner", null).raw()).contains("dashboard-dates");
        // the refresh button works at most every 30 seconds
        var first = ok(send("POST", "/api/dashboard/refresh", "omkar.owner", null)).body().get("refreshedAt").asString();
        clock.advance(Duration.ofSeconds(10));
        assertThat(ok(send("POST", "/api/dashboard/refresh", "omkar.owner", null)).body().get("refreshedAt").asString()).isEqualTo(first);
        clock.advance(Duration.ofSeconds(25));
        assertThat(ok(send("POST", "/api/dashboard/refresh", "omkar.owner", null)).body().get("refreshedAt").asString()).isNotEqualTo(first);
    }

    @Test void eachHospitalSeesOnlyItsOwnSummary() {
        refresher.refresh(TestData.TENANT_A, false);
        refresher.refresh(TestData.TENANT_B, true);
        refresher.run();   // the scheduled job: every registered hospital
        scope(TestData.TENANT_B);
        try {
            assertThat(app.sql("SELECT count(*) FROM dash_day WHERE facility_id <> ?").param(TestData.FACILITY_B).query(Long.class).single()).isZero();
            assertThat(app.sql("SELECT count(*) FROM dash_now").query(Long.class).single()).isEqualTo(1);
        } finally { scope(TestData.TENANT_A); }
        assertThat(app.sql("SELECT count(*) FROM dash_day WHERE facility_id = ?").param(TestData.FACILITY_B).query(Long.class).single()).isZero();
        assertThat(app.sql("SELECT count(*) FROM dash_tenant WHERE tenant_id IN (?, ?) AND refreshed_at IS NOT NULL")
            .params(TestData.TENANT_A, TestData.TENANT_B).query(Long.class).single()).isEqualTo(2);
    }
}
