package in.amracare.opd;

import in.amracare.support.DatabaseIT;
import in.amracare.support.TestData;
import in.amracare.support.TestTokens;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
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

/**
 * DEV-025 done-when: leave and session changes reflected in slots. Real HTTP and database. Every test adds its own
 * doctor, and works on Mondays at least a week ahead (MON), so tests do not meet each other or the past.
 */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestTokens.class)
class SchedulesIT extends DatabaseIT {
    @LocalServerPort int port;
    final HttpClient http = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Kolkata"));
    static final LocalDate MON = TODAY.with(java.time.temporal.TemporalAdjusters.next(DayOfWeek.MONDAY)).plusWeeks(1);
    static final String A = TestData.FACILITY_A.toString(), A2 = TestData.FACILITY_A2.toString();

    @BeforeEach void seed() { TestData.ensureSeeded(); }

    record Res(int status, JsonNode body, String raw) {}

    Res send(String method, String path, String token, Object body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
            .header("X-Facility-Id", A);
        if (!method.equals("GET")) b.header("Idempotency-Key", "k-" + UUID.randomUUID());
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        var r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        return new Res(r.statusCode(), r.body().isBlank() ? null : json.readTree(r.body()), r.body());
    }
    Res admin(String path, Object body) throws Exception { return send("POST", path, "two-ajay.admin", body); }
    Res get(String path) throws Exception { return send("GET", path, "rita.reception", null); }

    String doctor(String name) throws Exception {
        var r = admin("/api/doctors", Map.of("fullName", name, "specialty", "General Medicine", "slotMinutes", 10));
        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        return r.body().get("id").asString();
    }
    JsonNode rule(String doctor, int weekday, String start, String end, String branch) throws Exception {
        var r = admin("/api/schedule-rules", Map.of("doctorId", doctor, "facilityId", branch, "weekday", weekday,
            "start", start, "end", end, "room", "OPD 1", "validFrom", TODAY.toString()));
        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        return r.body();
    }
    /** Sessions of one doctor at the working branch (A), or all branches. */
    JsonNode sessions(String doctor, LocalDate from, int days, boolean allBranches) throws Exception {
        var r = send("GET", "/api/sessions?from=" + from + "&days=" + days + "&doctorId=" + doctor + "&allBranches=" + allBranches,
            "two-ajay.admin", null);
        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        return r.body();
    }
    static String status(JsonNode sessions) { return sessions.get(0).get("status").asString(); }

    // ------------------------------------------------------------ doctors

    @Test void doctorsAndPermissions() throws Exception {
        String id = doctor("Dr. Asha Ingole");
        assertThat(get("/api/doctors").raw()).contains("Dr. Asha Ingole");
        assertThat(send("GET", "/api/doctors", "nina.nurse", null).status()).isEqualTo(200);
        assertThat(send("GET", "/api/doctors", "pat.pharmacist", null).status()).isEqualTo(200);   // DEV-075: anyone who bills names the doctor on a line
        assertThat(send("POST", "/api/doctors", "rita.reception", Map.of("fullName", "X", "specialty", "Y")).status()).isEqualTo(403);
        assertThat(admin("/api/doctors", Map.of("fullName", " ", "specialty", "Y")).status()).isEqualTo(400);

        var upd = Map.of("fullName", "Dr. Asha Ingole", "specialty", "Dermatology", "slotMinutes", 12, "active", false, "version", 0);
        var off = send("PUT", "/api/doctors/" + id, "ajay.admin", upd);
        assertThat(off.status()).as(off.raw()).isEqualTo(200);
        assertThat(off.body().get("active").asBoolean()).isFalse();
        assertThat(send("PUT", "/api/doctors/" + id, "ajay.admin", upd).raw()).contains("changed-by-someone-else");
        assertThat(get("/api/doctors").raw()).doesNotContain("Dr. Asha Ingole");
        assertThat(get("/api/doctors?includeInactive=true").raw()).contains("Dr. Asha Ingole");
        assertThat(admin("/api/schedule-rules", Map.of("doctorId", id, "facilityId", A, "weekday", 1, "start", "10:00", "end", "12:00")).raw())
            .contains("doctor-inactive");
    }

    // ------------------------------------------------------------ weekly timetable

    @Test void weeklySessionsWithSlotsAndNoDoubleBooking() throws Exception {
        String d = doctor("Dr. Vinod Thakre");
        rule(d, 1, "10:00", "13:00", A);
        var week = sessions(d, MON, 7, false);
        assertThat(week).hasSize(1);
        var s = week.get(0);
        assertThat(s.get("date").asString()).isEqualTo(MON.toString());
        assertThat(s.get("status").asString()).isEqualTo("OPEN");
        assertThat(s.get("slots")).hasSize(18);
        assertThat(s.get("facilityName").asString()).isEqualTo("Main");
        assertThat(s.get("doctorName").asString()).isEqualTo("Dr. Vinod Thakre");
        assertThat(get("/api/sessions?from=" + MON + "&days=1").raw()).contains("Dr. Vinod Thakre");   // reception sees it

        // the same doctor cannot be in two places at once
        var clash = admin("/api/schedule-rules", Map.of("doctorId", d, "facilityId", A2, "weekday", 1, "start", "12:30", "end", "14:00"));
        assertThat(clash.raw()).contains("schedule-overlap").contains("another branch");
        assertThat(admin("/api/schedule-rules", Map.of("doctorId", d, "facilityId", A2, "weekday", 1, "start", "13:00", "end", "14:00")).status())
            .isEqualTo(201);
        assertThat(sessions(d, MON, 1, true)).hasSize(2);
        assertThat(sessions(d, MON, 1, false)).hasSize(1);

        // an admin of one branch cannot set the other branch's timetable; the past cannot be changed
        assertThat(send("POST", "/api/schedule-rules", "ajay.admin",
            Map.of("doctorId", d, "facilityId", A2, "weekday", 2, "start", "10:00", "end", "11:00")).status()).isEqualTo(403);
        assertThat(admin("/api/schedule-rules", Map.of("doctorId", d, "facilityId", A, "weekday", 2, "start", "10:00", "end", "11:00",
            "validFrom", TODAY.minusDays(1).toString())).raw()).contains("date-in-past");
        assertThat(send("GET", "/api/sessions?days=40", "rita.reception", null).raw()).contains("days-out-of-range");
    }

    @Test void ec16_nightClinicBelongsToTheDayItStarts() throws Exception {
        String d = doctor("Dr. Night Owl");
        rule(d, 1, "21:00", "01:00", A);
        var s = sessions(d, MON, 1, false).get(0);
        assertThat(s.get("start").asString()).startsWith(MON + "T21:00");
        assertThat(s.get("end").asString()).startsWith(MON.plusDays(1) + "T01:00");
        assertThat(s.get("slots")).hasSize(24);
        assertThat(sessions(d, MON.plusDays(1), 1, false)).isEmpty();
        // a Tuesday 00:30 session would run into Monday night
        assertThat(admin("/api/schedule-rules", Map.of("doctorId", d, "facilityId", A, "weekday", 2, "start", "00:30", "end", "02:00")).raw())
            .contains("schedule-overlap");
    }

    @Test void newHoursFromADateKeepTheWeeksBefore() throws Exception {
        String d = doctor("Dr. Kiran Mohod");
        var r = rule(d, 1, "10:00", "13:00", A);
        var changed = admin("/api/schedule-rules/" + r.get("id").asString() + "/change",
            Map.of("start", "16:00", "end", "18:00", "slotMinutes", 15, "fromDate", MON.plusWeeks(1).toString()));
        assertThat(changed.status()).as(changed.raw()).isEqualTo(200);
        var three = sessions(d, MON, 15, false);
        assertThat(three).extracting(x -> x.get("start").asString().substring(11, 16)).containsExactly("10:00", "16:00", "16:00");
        assertThat(three.get(1).get("slots")).hasSize(8);
        var rules = get("/api/doctors/" + d + "/rules").body();
        assertThat(rules).hasSize(2);

        var end = admin("/api/schedule-rules/" + changed.body().get("id").asString() + "/end", Map.of("fromDate", MON.plusWeeks(2).toString()));
        assertThat(end.status()).as(end.raw()).isEqualTo(200);
        assertThat(sessions(d, MON, 21, false)).hasSize(2);
    }

    // ------------------------------------------------------------ leave and one-day changes

    @Test void leaveIsReflectedInSessionsAndSlots() throws Exception {
        String d = doctor("Dr. Leela Raut");
        rule(d, 1, "10:00", "13:00", A);
        rule(d, 1, "17:00", "19:00", A2);
        var leave = admin("/api/doctors/" + d + "/leave", Map.of("fromDate", MON.toString(), "toDate", MON.plusDays(2).toString(),
            "reason", "Family wedding"));
        assertThat(leave.status()).as(leave.raw()).isEqualTo(201);
        assertThat(leave.body().get("sessionsAffected").asInt()).isEqualTo(2);
        var both = sessions(d, MON, 1, true);
        assertThat(both).allSatisfy(s -> {
            assertThat(s.get("status").asString()).isEqualTo("ON_LEAVE");
            assertThat(s.get("reason").asString()).isEqualTo("Family wedding");
            assertThat(s.get("slots")).isEmpty();
        });
        assertThat(sessions(d, MON.plusWeeks(1), 1, true)).allSatisfy(s -> assertThat(s.get("status").asString()).isEqualTo("OPEN"));
        assertThat(admin("/api/doctors/" + d + "/leave", Map.of("fromDate", MON.plusDays(1).toString(), "toDate", MON.plusDays(4).toString(),
            "reason", "again")).raw()).contains("leave-overlaps");
        assertThat(admin("/api/sessions/extra", Map.of("doctorId", d, "facilityId", A, "date", MON.plusDays(1).toString(),
            "start", "10:00", "end", "11:00", "reason", "camp")).raw()).contains("doctor-on-leave");

        var undo = admin("/api/schedule-exceptions/" + leave.body().get("id").asString() + "/undo", Map.of("reason", "wedding postponed"));
        assertThat(undo.status()).as(undo.raw()).isEqualTo(200);
        assertThat(sessions(d, MON, 1, true)).allSatisfy(s -> assertThat(s.get("status").asString()).isEqualTo("OPEN"));
        assertThat(admin("/api/schedule-exceptions/" + leave.body().get("id").asString() + "/undo", Map.of("reason", "x")).raw())
            .contains("already-undone");

        // leave at one branch only
        admin("/api/doctors/" + d + "/leave", Map.of("fromDate", MON.toString(), "toDate", MON.toString(), "facilityId", A2, "reason", "Badnera closed"));
        assertThat(sessions(d, MON, 1, true)).extracting(s -> s.get("facilityName").asString() + " " + s.get("status").asString())
            .containsExactly("Main OPEN", "Second ON_LEAVE");
        var list = get("/api/doctors/" + d + "/exceptions?from=" + MON + "&to=" + MON.plusDays(6)).body();
        assertThat(list).hasSize(2);
        assertThat(list.get(0).get("undoneAt").isNull()).isTrue();     // active first
    }

    @Test void oneDayCancelChangeAndExtra() throws Exception {
        String d = doctor("Dr. Sunil Bobde");
        var r = rule(d, 1, "10:00", "13:00", A);
        String rule = r.get("id").asString();

        var cancel = admin("/api/sessions/cancel", Map.of("ruleId", rule, "date", MON.toString(), "reason", "Doctor in surgery"));
        assertThat(cancel.status()).as(cancel.raw()).isEqualTo(201);
        assertThat(status(sessions(d, MON, 1, false))).isEqualTo("CANCELLED");
        assertThat(admin("/api/sessions/cancel", Map.of("ruleId", rule, "date", MON.toString(), "reason", "again")).raw()).contains("already-changed");
        assertThat(admin("/api/sessions/cancel", Map.of("ruleId", rule, "date", MON.plusDays(1).toString(), "reason", "x")).raw())
            .contains("no-session-that-day");
        admin("/api/schedule-exceptions/" + cancel.body().get("id").asString() + "/undo", Map.of("reason", "surgery moved"));

        var change = admin("/api/sessions/change", Map.of("ruleId", rule, "date", MON.toString(), "start", "11:00", "end", "12:00",
            "slotMinutes", 15, "reason", "Late start"));
        assertThat(change.status()).as(change.raw()).isEqualTo(201);
        var s = sessions(d, MON, 1, false).get(0);
        assertThat(s.get("changed").asBoolean()).isTrue();
        assertThat(s.get("slots")).hasSize(4);
        assertThat(s.get("reason").asString()).isEqualTo("Late start");
        assertThat(sessions(d, MON.plusWeeks(1), 1, false).get(0).get("slots")).hasSize(18);   // only that day

        var extra = admin("/api/sessions/extra", Map.of("doctorId", d, "facilityId", A2, "date", MON.plusDays(1).toString(),
            "start", "09:00", "end", "10:00", "slotMinutes", 20, "reason", "Health camp"));
        assertThat(extra.status()).as(extra.raw()).isEqualTo(201);
        var x = sessions(d, MON.plusDays(1), 1, true).get(0);
        assertThat(x.get("extra").asBoolean()).isTrue();
        assertThat(x.get("key").asString()).startsWith("X:");
        assertThat(x.get("slots")).hasSize(3);
        assertThat(admin("/api/sessions/extra", Map.of("doctorId", d, "facilityId", A2, "date", MON.toString(),
            "start", "11:30", "end", "12:30", "reason", "clash")).raw()).contains("schedule-overlap");   // runs into the changed hours
        assertThat(admin("/api/sessions/extra", Map.of("doctorId", d, "facilityId", A, "date", MON.toString(),
            "start", "12:00", "end", "12:30", "reason", "fits")).status()).isEqualTo(201);
        assertThat(send("POST", "/api/sessions/cancel", "rita.reception", Map.of("ruleId", rule, "date", MON.plusWeeks(2).toString(),
            "reason", "x")).status()).isEqualTo(403);

        var actions = JdbcClient.create(new SingleConnectionDataSource(DatabaseIT.jdbcUrl(), "amracare_app", "amracare", true));
        actions.sql("SELECT set_config('app.tenant_id', ?, false)").param(TestData.TENANT_A.toString()).query(String.class).single();
        assertThat(actions.sql("SELECT DISTINCT action FROM audit_event WHERE entity_id = ?::uuid").param(d).query(String.class).list())
            .contains("schedule.doctor.added", "schedule.rule.added", "schedule.session.cancelled", "schedule.exception.undone",
                "schedule.session.changed", "schedule.session.extra");
    }
}
