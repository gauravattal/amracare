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

/** DEV-077 done-when: EC-51 passes (handbook 9bb) — a night shift belongs to its start date and splits its minutes by date;
 *  duties never overlap; a swap is asked, accepted and approved by someone else, and the duties move. */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class RosterIT extends DatabaseIT {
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

    @Test void ec51ANightShiftBelongsToItsStartDateAndSwapsMoveDuties() throws Exception {
        clock.setIst(LocalDateTime.of(2028, 3, 1, 10, 0));
        String asha = "asha" + run, bina = "bina" + run;
        String a = staff(asha, "Asha Kamble " + run), b = staff(bina, "Bina More " + run);
        String code = run.substring(0, 2).toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "X");
        // shifts: morning, an early one, and a night that ends the next day
        assertThat(send("POST", "/api/shifts", asha + ".nurse", Map.of("code", "M" + code, "name", "Morning", "startsAt", "07:00", "endsAt", "15:00", "breakMinutes", 30)).status()).isEqualTo(403);
        assertThat(send("POST", "/api/shifts", "ajay.admin", Map.of("code", "X" + code, "name", "Tiny", "startsAt", "07:00", "endsAt", "07:15", "breakMinutes", 0)).raw()).contains("shift-too-short");
        ok(send("POST", "/api/shifts", "ajay.admin", Map.of("code", "M" + code, "name", "Morning", "startsAt", "07:00", "endsAt", "15:00", "breakMinutes", 30)));
        ok(send("POST", "/api/shifts", "ajay.admin", Map.of("code", "E" + code, "name", "Early", "startsAt", "06:00", "endsAt", "14:00", "breakMinutes", 30)));
        var shifts = ok(send("POST", "/api/shifts", "ajay.admin", Map.of("code", "N" + code, "name", "Night", "startsAt", "22:00", "endsAt", "07:00", "breakMinutes", 60))).body();
        assertThat(send("POST", "/api/shifts", "ajay.admin", Map.of("code", "n" + code, "name", "Night 2", "startsAt", "21:00", "endsAt", "07:00", "breakMinutes", 60)).raw()).contains("shift-exists");
        Map<String, JsonNode> s = new HashMap<>();
        for (var x : shifts) s.put(x.get("code").asString().substring(0, 1), x);
        for (var x : shifts) if (x.get("code").asString().endsWith(code)) s.put(x.get("code").asString().substring(0, 1), x);
        assertThat(s.get("N").get("overnight").asBoolean()).isTrue();
        assertThat(s.get("N").get("paidMinutes").asInt()).isEqualTo(480);
        String M = id(s.get("M")), E = id(s.get("E")), N = id(s.get("N"));

        // Asha nights on the 5th; Bina mornings on the 6th
        assertThat(send("POST", "/api/roster", asha + ".nurse", Map.of("duties", List.of(duty(a, "2028-03-05", N)))).status()).isEqualTo(403);
        assertThat(send("POST", "/api/roster", "ajay.admin", Map.of("duties", List.of(duty(a, "2028-02-29", N)))).raw()).contains("duty-in-past");
        var made = ok(send("POST", "/api/roster", "ajay.admin", Map.of("duties", List.of(duty(a, "2028-03-05", N), duty(b, "2028-03-06", M))))).body();
        String aNight = id(made.get(0)), bMorning = id(made.get(1));
        // the next morning touches her night (07:00) and is allowed; an early shift overlaps it, and the whole batch is refused
        var refused = send("POST", "/api/roster", "ajay.admin", Map.of("duties", List.of(duty(b, "2028-03-07", M), duty(a, "2028-03-06", E))));
        assertThat(refused.raw()).contains("roster-overlap").contains("Asha Kamble");
        assertThat(who(day("ajay.admin", "2028-03-07"), "M" + code)).isEmpty();   // all or none

        // EC-51: the night belongs to the 5th, with 120 minutes on the 5th and 420 on the 6th
        var fifth = day(asha + ".nurse", "2028-03-05");
        assertThat(who(fifth, "N" + code)).containsExactly("Asha Kamble " + run);
        assertThat(who(day(asha + ".nurse", "2028-03-06"), "N" + code)).isEmpty();
        JsonNode night = null;
        for (var d : fifth) if (id(d).equals(aNight)) night = d;
        assertThat(night.get("overnight").asBoolean()).isTrue();
        assertThat(night.get("startsAt").asString()).isEqualTo("2028-03-05T16:30:00Z");
        assertThat(night.get("endsAt").asString()).isEqualTo("2028-03-06T01:30:00Z");
        assertThat(night.get("paidMinutes").asInt()).isEqualTo(480);
        assertThat(night.get("minutesByDate").toString()).isEqualTo("[{\"date\":\"2028-03-05\",\"minutes\":120},{\"date\":\"2028-03-06\",\"minutes\":420}]");
        assertThat(ok(send("GET", "/api/roster?from=2028-03-01&to=2028-03-31&mine=true", asha + ".nurse", null)).body()).hasSize(1);
        assertThat(send("GET", "/api/roster?from=2028-03-01&to=2028-04-15", asha + ".nurse", null).raw()).contains("bad-range");

        // a swap: Asha asks Bina to exchange; Bina accepts; someone else approves
        assertThat(send("POST", "/api/shift-swaps", bina + ".nurse", Map.of("fromDutyId", aNight, "toStaffId", b, "reason", "Exam")).raw()).contains("not-your-duty");
        var swap = ok(send("POST", "/api/shift-swaps", asha + ".nurse", Map.of("fromDutyId", aNight, "toStaffId", b, "toDutyId", bMorning, "reason", "Family function"))).body();
        String sw = id(swap);
        assertThat(swap.get("canWithdraw").asBoolean()).isTrue();
        assertThat(send("POST", "/api/shift-swaps", asha + ".nurse", Map.of("fromDutyId", aNight, "toStaffId", b, "reason", "Again")).raw()).contains("swap-open");
        assertThat(send("POST", "/api/roster/" + aNight + "/cancel", "ajay.admin", Map.of("reason", "Not needed")).raw()).contains("swap-open");
        assertThat(send("POST", "/api/shift-swaps/" + sw + "/approve", "ajay.admin", Map.of()).raw()).contains("swap-not-accepted");
        assertThat(send("POST", "/api/shift-swaps/" + sw + "/accept", asha + ".nurse", null).raw()).contains("not-asked");
        var mine = ok(send("GET", "/api/shift-swaps", bina + ".nurse", null)).body();
        assertThat(mine.findValuesAsString("id")).contains(sw);
        for (var x : mine) if (id(x).equals(sw)) assertThat(x.get("canAnswer").asBoolean()).isTrue();
        ok(send("POST", "/api/shift-swaps/" + sw + "/accept", bina + ".nurse", null));
        assertThat(send("POST", "/api/shift-swaps/" + sw + "/approve", asha + ".nurse", Map.of()).status()).isEqualTo(403);
        var done = ok(send("POST", "/api/shift-swaps/" + sw + "/approve", "ajay.admin", Map.of("note", "OK"))).body();
        assertThat(done.get("status").asString()).isEqualTo("APPROVED");
        assertThat(who(day("ajay.admin", "2028-03-05"), "N" + code)).containsExactly("Bina More " + run);
        assertThat(who(day("ajay.admin", "2028-03-06"), "M" + code)).containsExactly("Asha Kamble " + run);
        for (var d : day("ajay.admin", "2028-03-05")) if (d.get("shiftCode").asString().equals("N" + code)) assertThat(d.get("source").asString()).isEqualTo("SWAP");

        // a give-away that would overlap the colleague's duties is refused at approval and nothing moves
        var early = ok(send("POST", "/api/roster", "ajay.admin", Map.of("duties", List.of(duty(a, "2028-03-08", E))))).body();
        ok(send("POST", "/api/roster", "ajay.admin", Map.of("duties", List.of(duty(b, "2028-03-07", N)))));   // Bina: night of the 7th until 07:00 on the 8th
        String give = id(ok(send("POST", "/api/shift-swaps", asha + ".nurse", Map.of("fromDutyId", id(early.get(0)), "toStaffId", b, "reason", "Unwell"))).body());
        ok(send("POST", "/api/shift-swaps/" + give + "/accept", bina + ".nurse", null));
        assertThat(send("POST", "/api/shift-swaps/" + give + "/approve", "ajay.admin", Map.of()).raw()).contains("roster-overlap").contains("Bina More");
        assertThat(who(day("ajay.admin", "2028-03-08"), "E" + code)).containsExactly("Asha Kamble " + run);
        ok(send("POST", "/api/shift-swaps/" + give + "/withdraw", asha + ".nurse", null));
        assertThat(send("POST", "/api/shift-swaps/" + give + "/withdraw", asha + ".nurse", null).raw()).contains("swap-decided");

        // the database refuses what the service would never do
        assertThat(catchThrowable(() -> app.sql("DELETE FROM roster_entry").update())).isNotNull();
        assertThat(catchThrowable(() -> app.sql("UPDATE roster_entry SET starts_at = now()").update())).isNotNull();
        assertThat(catchThrowable(() -> app.sql("UPDATE shift_swap SET decided_by = asked_by WHERE id = ?::uuid").param(sw).update())).isNotNull();
    }
}
