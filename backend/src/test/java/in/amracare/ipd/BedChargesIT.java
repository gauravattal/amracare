package in.amracare.ipd;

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
import java.time.LocalDateTime;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/** DEV-056 done-when: EC-36 for all three bed-day rules (handbook 9ap). */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class BedChargesIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired TestClock.Settable clock;
    @Autowired BedChargeJob job;
    @Autowired in.amracare.numbering.NumberSeries numbers;
    final HttpClient http = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    static final String A = TestData.FACILITY_A.toString();
    final String run = UUID.randomUUID().toString().substring(0, 6).toUpperCase(Locale.ROOT);
    static JdbcClient app;
    static int phone;

    @BeforeEach void setUp() {
        TestData.ensureSeeded();
        for (var s : Map.of("mrn", "TA1", "mrn-temp", "TT1").entrySet()) {
            try { numbers.configure(TestData.TENANT_A, TestData.FACILITY_A, s.getKey(), s.getValue()); }
            catch (in.amracare.shared.UserError e) { if (!e.code().equals("series-exists")) throw e; }
        }
        if (app == null) app = JdbcClient.create(new SingleConnectionDataSource(DatabaseIT.jdbcUrl(), "amracare_app", "amracare", true));
        app.sql("SELECT set_config('app.tenant_id', ?, false)").param(TestData.TENANT_A.toString()).query(String.class).single();
    }
    @AfterEach void tearDown() throws Exception {
        clock.reset();
        send("PUT", "/api/ipd-settings", "ajay.admin", Map.of("bedDayRule", "CALENDAR_DAY", "minStayHours", 6, "version", setting().get("version").asInt()));
    }

    record Res(int status, JsonNode body, String raw) {}
    Res send(String method, String path, String token, Object body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Authorization", "Bearer " + token).header("Content-Type", "application/json").header("X-Facility-Id", A);
        if (!method.equals("GET")) b.header("Idempotency-Key", "k-" + UUID.randomUUID());
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        var r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        return new Res(r.statusCode(), r.body().isBlank() ? null : json.readTree(r.body()), r.body());
    }
    Res ok(Res r) { assertThat(r.status()).as(r.raw()).isBetween(200, 204); return r; }
    static String id(JsonNode n) { return n.get("id").asString(); }
    JsonNode setting() throws Exception { return ok(send("GET", "/api/ipd-settings", "ajay.admin", null)).body(); }
    void rule(String r) throws Exception { ok(send("PUT", "/api/ipd-settings", "ajay.admin", Map.of("bedDayRule", r, "minStayHours", 6, "version", setting().get("version").asInt()))); }
    void at(int day, int h, int m) { clock.setIst(LocalDateTime.of(2028, 2, day, h, m)); }   // February 2028: 29 days

    record Ward(String general, String icu, List<String> beds, String icuBed) {}
    Ward ward() throws Exception {
        String g = id(ok(send("POST", "/api/charge-items", "ajay.admin", Map.of("code", "BG" + run, "name", "General bed " + run, "kind", "ROOM", "price", "1500", "taxCategory", "EXEMPT"))).body());
        String i = id(ok(send("POST", "/api/charge-items", "ajay.admin", Map.of("code", "BI" + run, "name", "ICU bed " + run, "kind", "ROOM", "price", "6000", "taxCategory", "EXEMPT"))).body());
        String gc = id(ok(send("POST", "/api/bed-classes", "ajay.admin", Map.of("name", "General " + run, "chargeItemId", g))).body());
        String ic = id(ok(send("POST", "/api/bed-classes", "ajay.admin", Map.of("name", "ICU " + run, "chargeItemId", i))).body());
        String w = id(ok(send("POST", "/api/wards", "ajay.admin", Map.of("name", "Bed day ward " + run, "kind", "GENERAL"))).body());
        List<String> beds = new ArrayList<>();
        for (var b : ok(send("POST", "/api/wards/" + w + "/beds", "ajay.admin", Map.of("bedClassId", gc, "codes", List.of("D1", "D2", "D3")))).body().get("beds")) beds.add(id(b));
        var icu = ok(send("POST", "/api/wards/" + w + "/beds", "ajay.admin", Map.of("bedClassId", ic, "codes", List.of("DI1")))).body().get("beds");
        String icuBed = null;
        for (var b : icu) if (b.get("code").asString().equals("DI1")) icuBed = id(b);
        return new Ward(g, i, beds, icuBed);
    }
    String admit(String bed, String name) throws Exception {
        String doc = id(ok(send("POST", "/api/doctors", "ajay.admin", Map.of("fullName", "Dr. Bed " + run + (++phone), "specialty", "General Medicine"))).body());
        String p = id(ok(send("POST", "/api/patients", "rita.reception", Map.of("fullName", name + " " + run, "sex", "MALE", "ageYears", 60,
            "phone", "98073" + String.format("%05d", (System.nanoTime() / 1000 + phone) % 100000), "confirmedNew", true))).body());
        return id(ok(send("POST", "/api/admissions", "rita.reception", Map.of("patientId", p, "bedId", bed, "doctorId", doc, "reason", "Chest pain"))).body());
    }
    /** The bed days charged now (lines not reversed), as "day:class-rupees". */
    List<String> days(String admission) throws Exception {
        List<String> out = new ArrayList<>();
        for (var l : ok(send("GET", "/api/admissions/" + admission + "/charges", "bina.billing", null)).body().get("lines"))
            if (l.get("kind").asString().equals("BED") && !l.hasNonNull("reverses") && !l.get("reversed").asBoolean())
                out.add(l.get("bedDay").asInt() + ":" + l.get("amount").asString());
        return out;
    }

    @Test void ec36InBeforeMidnightOutNextMorningUnderEachRule() throws Exception {
        Ward w = ward();
        at(28, 22, 30);                                     // 28 February 2028, 22:30
        rule("CALENDAR_DAY");
        String cal = admit(w.beds().get(0), "Calendar");
        rule("TWENTY_FOUR_HOURS");
        String cyc = admit(w.beds().get(1), "Cycle");
        rule("MINIMUM_STAY");
        String min = admit(w.beds().get(2), "Minimum");
        rule("CALENDAR_DAY");                               // a later change does not touch stays already begun

        // day 1 is charged the moment the patient is admitted
        for (String a : List.of(cal, cyc, min)) assertThat(days(a)).containsExactly("1:1500.00");

        // midnight: a new calendar day (29 February, a leap day); the 24-hour stays are still in their first day
        at(29, 0, 1);
        job.runFor(TestData.TENANT_A);
        assertThat(days(cal)).containsExactly("1:1500.00", "2:1500.00");
        assertThat(days(cyc)).containsExactly("1:1500.00");
        assertThat(days(min)).containsExactly("1:1500.00");

        // EC-36: discharged at 09:00 next morning, each is charged by its own rule; running again writes nothing
        at(29, 9, 0);
        job.runFor(TestData.TENANT_A);
        assertThat(job.runFor(TestData.TENANT_A)).isZero();
        assertThat(days(cal)).hasSize(2);
        assertThat(days(cyc)).hasSize(1);
        assertThat(days(min)).hasSize(1);

        // 24 hours and a minute: the cycle stay begins day 2; the minimum-stay one waits for 6 hours more
        at(29, 22, 31);
        job.runFor(TestData.TENANT_A);
        assertThat(days(cyc)).hasSize(2);
        assertThat(days(min)).hasSize(1);
        clock.setIst(LocalDateTime.of(2028, 3, 1, 4, 29));
        job.runFor(TestData.TENANT_A);
        assertThat(days(min)).hasSize(1);
        clock.setIst(LocalDateTime.of(2028, 3, 1, 4, 30));   // 30 hours: the part after 24 reaches 6
        job.runFor(TestData.TENANT_A);
        assertThat(days(min)).hasSize(2);
        assertThat(days(cal)).hasSize(3);                    // 28 Feb, 29 Feb, 1 Mar
        var lines = ok(send("GET", "/api/admissions/" + cal + "/charges", "bina.billing", null)).body().get("lines");
        assertThat(lines.findValuesAsString("description")).anyMatch(d -> d.startsWith("Bed day 2 (29 Feb 2028)"));
        assertThat(lines.get(0).get("canUndo").asBoolean()).isFalse();           // bed days are not undone at the ward

        // moved to ICU at 10:00 on 1 March: today is posted again at the ICU rate, the General line reversed
        clock.setIst(LocalDateTime.of(2028, 3, 1, 10, 0));
        var adm = ok(send("GET", "/api/admissions/" + cal, "rita.reception", null)).body();
        ok(send("POST", "/api/admissions/" + cal + "/transfer", "rita.reception", Map.of("bedId", w.icuBed(), "version", adm.get("version").asInt())));
        assertThat(days(cal)).containsExactly("1:1500.00", "2:1500.00", "3:6000.00");
        var total = ok(send("GET", "/api/admissions/" + cal + "/charges", "bina.billing", null)).body();
        assertThat(total.get("total").asString()).isEqualTo("9000.00");
        assertThat(app.sql("SELECT count(*) FROM ipd_charge WHERE admission_id = ?::uuid AND kind = 'BED' AND reverses IS NOT NULL AND reason LIKE 'Bed changed: day 3 is now ICU%'")
            .param(cal).query(Long.class).single()).isEqualTo(1);
        assertThat(job.runFor(TestData.TENANT_A)).isZero();

        // a bed day cannot be "undone" as a consumable
        String bedGroup = lines.get(0).get("groupId").asString();
        assertThat(send("POST", "/api/admissions/" + cal + "/consumables/" + bedGroup + "/undo", "nina.nurse", Map.of("reason", "Not a consumable")).raw()).contains("charge-not-found");
    }

    @Test void onlySettingsManagersChangeTheRule() throws Exception {
        assertThat(send("PUT", "/api/ipd-settings", "nina.nurse", Map.of("bedDayRule", "TWENTY_FOUR_HOURS", "minStayHours", 6, "version", 1)).status()).isEqualTo(403);
        ok(send("GET", "/api/ipd-settings", "nina.nurse", null));
        ok(send("GET", "/api/ipd-settings", "bina.billing", null));
        assertThat(send("PUT", "/api/ipd-settings", "ajay.admin", Map.of("bedDayRule", "MINIMUM_STAY", "minStayHours", 30, "version", setting().get("version").asInt())).status()).isEqualTo(400);
        assertThat(send("PUT", "/api/ipd-settings", "ajay.admin", Map.of("bedDayRule", "MINIMUM_STAY", "minStayHours", 4, "version", 99)).raw()).contains("setting-changed");
    }
}
