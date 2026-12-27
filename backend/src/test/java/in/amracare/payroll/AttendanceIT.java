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

/** DEV-078 done-when: EC-52 passes (handbook 9bc) — a check-in left open is flagged the next morning and only a supervisor
 *  confirms the hours; punches need the branch's place and a selfie; a night duty's check-out next morning is normal. */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class AttendanceIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired TestClock.Settable clock;
    @Autowired AttendanceJob job;
    final HttpClient http = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    static final String A = TestData.FACILITY_A.toString();
    static JdbcClient app;
    final String run = UUID.randomUUID().toString().substring(0, 6).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "x");
    static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 16, 'J', 'F', 'I', 'F', 0};
    static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10};
    static final double LAT = 20.932, LNG = 77.7523;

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

    Res punch(String token, String kind, double lat, double lng, int accuracy, String uploadId, byte[] selfie) throws Exception {
        String b = "----amracare" + UUID.randomUUID();
        var out = new java.io.ByteArrayOutputStream();
        if (selfie != null) {
            out.write(("--" + b + "\r\nContent-Disposition: form-data; name=\"selfie\"; filename=\"me.jpg\"\r\nContent-Type: image/jpeg\r\n\r\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            out.write(selfie);
            out.write("\r\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        out.write(("--" + b + "--\r\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        String q = "kind=" + kind + "&latitude=" + lat + "&longitude=" + lng + "&accuracyM=" + accuracy + "&uploadId=" + uploadId;
        var r = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/attendance/punch?" + q))
            .header("Content-Type", "multipart/form-data; boundary=" + b).header("Authorization", "Bearer " + token).header("X-Facility-Id", A)
            .POST(HttpRequest.BodyPublishers.ofByteArray(out.toByteArray())).build(), HttpResponse.BodyHandlers.ofString());
        return new Res(r.statusCode(), r.body().isBlank() ? null : json.readTree(r.body()), r.body());
    }
    String up() { return "up" + UUID.randomUUID().toString().replace("-", "").substring(0, 12); }

    @Test void ec52AMissingCheckOutIsFlaggedNextMorningAndASupervisorConfirmsTheHours() throws Exception {
        clock.setIst(LocalDateTime.of(2028, 4, 3, 6, 0));
        String asha = "asha" + run, bina = "bina" + run, mgr = "mgr" + run;
        String a = staff(asha, "Asha Kamble " + run), b = staff(bina, "Bina More " + run);
        staff(mgr, "Manoj Supervisor " + run);
        var set = ok(send("GET", "/api/attendance/settings", asha + ".nurse", null)).body();
        assertThat(send("PUT", "/api/attendance/settings", asha + ".nurse", Map.of("latitude", LAT, "longitude", LNG, "radiusM", 150, "maxAccuracyM", 100,
            "selfieRequired", true, "version", set.get("version").asInt())).status()).isEqualTo(403);
        ok(send("PUT", "/api/attendance/settings", "ajay.admin", Map.of("latitude", LAT, "longitude", LNG, "radiusM", 150, "maxAccuracyM", 100,
            "selfieRequired", true, "version", set.get("version").asInt())));
        String code = run.substring(0, 2).toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "X");
        var shifts = ok(send("POST", "/api/shifts", "ajay.admin", Map.of("code", "A" + code, "name", "Morning", "startsAt", "07:00", "endsAt", "15:00", "breakMinutes", 30))).body();
        shifts = ok(send("POST", "/api/shifts", "ajay.admin", Map.of("code", "B" + code, "name", "Night", "startsAt", "22:00", "endsAt", "07:00", "breakMinutes", 60))).body();
        String M = null, N = null;
        for (var x : shifts) { if (x.get("code").asString().equals("A" + code)) M = id(x); if (x.get("code").asString().equals("B" + code)) N = id(x); }
        ok(send("POST", "/api/roster", "ajay.admin", Map.of("duties", List.of(duty(a, "2028-04-03", M), duty(b, "2028-04-04", N)))));

        // checking in: at the branch, exact enough, with a selfie (JPEG)
        clock.setIst(LocalDateTime.of(2028, 4, 3, 6, 55));
        assertThat(punch(asha + ".nurse", "IN", LAT + 0.01, LNG, 20, up(), JPEG).raw()).contains("outside-branch");
        assertThat(punch(asha + ".nurse", "IN", LAT, LNG, 500, up(), JPEG).raw()).contains("location-poor");
        assertThat(punch(asha + ".nurse", "IN", LAT, LNG, 20, up(), null).raw()).contains("selfie-needed");
        assertThat(punch(asha + ".nurse", "IN", LAT, LNG, 20, up(), PNG).raw()).contains("selfie-type");
        assertThat(punch("nobody" + run + ".nurse", "IN", LAT, LNG, 20, up(), JPEG).raw()).contains("not-on-roster");
        String u1 = up();
        var mine = ok(punch(asha + ".nurse", "IN", LAT + 0.0009, LNG, 20, u1, JPEG)).body();   // about 100 m away: inside 150 m
        assertThat(mine.get("open").get("status").asString()).isEqualTo("OPEN");
        assertThat(mine.get("open").get("day").asString()).isEqualTo("2028-04-03");
        assertThat(mine.get("open").get("dutyText").asString()).isEqualTo("A" + code + " 07:00–15:00");
        int distance = mine.get("open").get("punches").get(0).get("distanceM").asInt();
        assertThat(distance).isBetween(95, 105);
        assertThat(ok(punch(asha + ".nurse", "IN", LAT, LNG, 20, u1, JPEG)).body().get("open").get("punches")).hasSize(1);   // sent twice, saved once
        assertThat(punch(asha + ".nurse", "IN", LAT, LNG, 20, up(), JPEG).raw()).contains("already-in");

        // no check-out: not flagged that evening; flagged at 08:00 the next morning
        clock.setIst(LocalDateTime.of(2028, 4, 3, 20, 0));
        job.runFor(TestData.TENANT_A);
        assertThat(ok(send("GET", "/api/attendance/me", asha + ".nurse", null)).body().get("open").get("status").asString()).isEqualTo("OPEN");
        clock.setIst(LocalDateTime.of(2028, 4, 4, 8, 0));
        job.runFor(TestData.TENANT_A);
        assertThat(ok(send("GET", "/api/attendance/me", asha + ".nurse", null)).body().get("open").get("status").asString()).isEqualTo("FLAGGED");
        assertThat(punch(asha + ".nurse", "OUT", LAT, LNG, 20, up(), JPEG).raw()).contains("flagged-ask-supervisor");
        assertThat(send("GET", "/api/attendance/flagged", asha + ".nurse", null).status()).isEqualTo(403);
        String flaggedId = null;
        for (var d : ok(send("GET", "/api/attendance/flagged", "ajay.admin", null)).body()) if (d.get("staffName").asString().equals("Asha Kamble " + run)) flaggedId = id(d);
        assertThat(flaggedId).isNotNull();
        // the supervisor confirms she left at 15:10: 8 h 15 min
        assertThat(send("POST", "/api/attendance/" + flaggedId + "/confirm", "ajay.admin", Map.of("outAt", "2028-04-03T01:00:00Z", "note", "Before check-in")).raw()).contains("bad-end");
        var done = ok(send("POST", "/api/attendance/" + flaggedId + "/confirm", "ajay.admin", Map.of("outAt", "2028-04-03T09:40:00Z", "note", "Left after handover"))).body();
        assertThat(done.get("status").asString()).isEqualTo("CONFIRMED");
        assertThat(done.get("minutes").asInt()).isEqualTo(495);
        assertThat(done.get("confirmedName").asString()).isNotBlank();
        assertThat(send("POST", "/api/attendance/" + flaggedId + "/confirm", "ajay.admin", Map.of("outAt", "2028-04-03T09:40:00Z", "note", "Again")).raw()).contains("not-flagged");
        // a supervisor never confirms their own day
        clock.setIst(LocalDateTime.of(2028, 4, 4, 9, 0));
        ok(punch(mgr + ".admin", "IN", LAT, LNG, 20, up(), JPEG));
        clock.setIst(LocalDateTime.of(2028, 4, 5, 9, 0));
        job.runFor(TestData.TENANT_A);
        String own = id(ok(send("GET", "/api/attendance/me", mgr + ".admin", null)).body().get("open"));
        assertThat(send("POST", "/api/attendance/" + own + "/confirm", mgr + ".admin", Map.of("outAt", "2028-04-04T11:30:00Z", "note", "Mine")).raw()).contains("own-attendance");

        // EC-51 with EC-52: a night duty checked in at 21:55 belongs to the 4th; checking out at 07:05 the next morning is normal
        clock.setIst(LocalDateTime.of(2028, 4, 4, 21, 55));
        var night = ok(punch(bina + ".nurse", "IN", LAT, LNG, 20, up(), JPEG)).body().get("open");
        assertThat(night.get("day").asString()).isEqualTo("2028-04-04");
        clock.setIst(LocalDateTime.of(2028, 4, 5, 7, 5));
        var out = ok(punch(bina + ".nurse", "OUT", LAT, LNG, 20, up(), JPEG)).body();
        assertThat(out.get("open").isNull() || out.get("open").isMissingNode()).isTrue();
        assertThat(out.get("recent").get(0).get("status").asString()).isEqualTo("CLOSED");
        assertThat(out.get("recent").get(0).get("minutes").asInt()).isEqualTo(550);
        var day = ok(send("GET", "/api/attendance?day=2028-04-04", "ajay.admin", null)).body();
        assertThat(day.findValuesAsString("staffName")).contains("Bina More " + run);

        // selfies: only supervisors see them (audited), and they are erased after 90 days
        String punchId = mine.get("open").get("punches").get(0).get("id").asString();
        assertThat(send("GET", "/api/attendance/punches/" + punchId + "/selfie", asha + ".nurse", null).status()).isEqualTo(403);
        var photo = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/attendance/punches/" + punchId + "/selfie"))
            .header("Authorization", "Bearer ajay.admin").header("X-Facility-Id", A).build(), HttpResponse.BodyHandlers.ofByteArray());
        assertThat(photo.body()).isEqualTo(JPEG);
        clock.setIst(LocalDateTime.of(2028, 7, 3, 9, 0));
        job.runFor(TestData.TENANT_A);
        assertThat(send("GET", "/api/attendance/punches/" + punchId + "/selfie", "ajay.admin", null).raw()).contains("selfie-not-found");
        assertThat(catchThrowable(() -> app.sql("DELETE FROM attendance_punch").update())).isNotNull();
        assertThat(catchThrowable(() -> app.sql("UPDATE attendance_punch SET latitude = 0").update())).isNotNull();
        assertThat(catchThrowable(() -> app.sql("UPDATE attendance_day SET in_at = now()").update())).isNotNull();
    }
}
