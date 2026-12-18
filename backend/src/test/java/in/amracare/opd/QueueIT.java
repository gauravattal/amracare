package in.amracare.opd;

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
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DEV-027 done-when: EC-10 to EC-13 and EC-16 pass; reception can move the queue back or forward, jump to a token
 * number and restart numbering from a chosen number, each audited. Real HTTP and database; the clock is set by the
 * test. Every test adds its own doctor with a Monday session at least a week ahead (MON) and its own patients.
 */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class QueueIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired TestClock.Settable clock;
    @Autowired NumberSeries numbers;
    @Autowired org.springframework.transaction.support.TransactionTemplate tx;
    @Autowired JdbcClient jdbcApp;
    final HttpClient http = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    static final LocalDate MON = LocalDate.now(ZoneId.of("Asia/Kolkata"))
        .with(java.time.temporal.TemporalAdjusters.next(DayOfWeek.MONDAY)).plusWeeks(1);
    static final String A = TestData.FACILITY_A.toString();
    static int phone = 0;

    @BeforeEach void setUp() {
        TestData.ensureSeeded();
        for (var s : Map.of("mrn", "TA1", "mrn-temp", "TT1").entrySet()) {
            try { numbers.configure(TestData.TENANT_A, TestData.FACILITY_A, s.getKey(), s.getValue()); }
            catch (UserError e) { if (!e.code().equals("series-exists")) throw e; }
        }
        clock.setIst(MON.atTime(9, 0));
    }
    @AfterEach void tearDown() { clock.reset(); }

    // ------------------------------------------------------------ helpers

    record Res(int status, JsonNode body, String raw) {}

    Res send(String method, String path, String token, Object body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Authorization", "Bearer " + token).header("Content-Type", "application/json").header("X-Facility-Id", A);
        if (!method.equals("GET")) b.header("Idempotency-Key", "k-" + UUID.randomUUID());
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        var r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        return new Res(r.statusCode(), r.body().isBlank() ? null : json.readTree(r.body()), r.body());
    }
    Res post(String path, Object body) throws Exception { return send("POST", path, "rita.reception", body); }
    Res ok(Res r) { assertThat(r.status()).as(r.raw()).isBetween(200, 201); return r; }

    String doctor(String name) throws Exception {
        var d = send("POST", "/api/doctors", "ajay.admin", Map.of("fullName", name, "specialty", "General Medicine"));
        assertThat(d.status()).as(d.raw()).isEqualTo(201);
        return d.body().get("id").asString();
    }
    /** A Monday session from..to (10-minute slots) at branch A; returns the session key for MON. */
    String session(String doctorId, String from, String to) throws Exception {
        var r = send("POST", "/api/schedule-rules", "ajay.admin", Map.of("doctorId", doctorId, "facilityId", A,
            "weekday", 1, "start", from, "end", to, "slotMinutes", 10));
        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        return "R:" + r.body().get("id").asString() + ":" + MON;
    }
    String session(String doctorName, String from, String to, boolean unused) throws Exception { return session(doctor(doctorName), from, to); }
    String patient(String name) throws Exception {
        var r = post("/api/patients", Map.of("fullName", name, "sex", "MALE", "ageYears", 40,
            "phone", "98008" + String.format("%05d", ++phone), "confirmedNew", true));
        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        return r.body().get("id").asString();
    }
    JsonNode queue(String key) throws Exception {
        return ok(send("GET", "/api/queue?sessionKey=" + URLEncoder.encode(key, StandardCharsets.UTF_8), "rita.reception", null)).body();
    }
    Res issue(String key, String patient) throws Exception { return post("/api/queue/tokens", Map.of("sessionKey", key, "patientId", patient)); }
    int token(String key, String patient) throws Exception { return ok(issue(key, patient)).body().get("number").asInt(); }
    Res action(String verb, String key, Map<String, Object> extra) throws Exception {
        var body = new HashMap<String, Object>(extra);
        body.put("sessionKey", key);
        body.put("version", queue(key).get("version").asInt());
        return post("/api/queue/" + verb, body);
    }
    static List<Integer> waiting(JsonNode q) {
        List<Integer> out = new ArrayList<>();
        q.get("waiting").forEach(t -> out.add(t.get("number").asInt()));
        return out;
    }
    static Integer serving(JsonNode q) { return q.get("nowServing").isNull() ? null : q.get("nowServing").get("number").asInt(); }
    static String id(JsonNode q, int number) {
        for (var list : List.of("waiting", "skipped", "finished"))
            for (var t : q.get(list)) if (t.get("number").asInt() == number) return t.get("id").asString();
        if (!q.get("nowServing").isNull() && q.get("nowServing").get("number").asInt() == number) return q.get("nowServing").get("id").asString();
        throw new AssertionError("no token " + number);
    }
    static JdbcClient app;
    /** One connection for the whole class (a new one per call would run the database out of connections). */
    static synchronized JdbcClient asApp() {
        if (app == null) {
            app = JdbcClient.create(new SingleConnectionDataSource(DatabaseIT.jdbcUrl(), "amracare_app", "amracare", true));
            app.sql("SELECT set_config('app.tenant_id', ?, false)").param(TestData.TENANT_A.toString()).query(String.class).single();
        }
        return app;
    }
    static int messages(String patient, String template) {
        return asApp().sql("SELECT count(*) FROM notification_message WHERE patient_id = ?::uuid AND template_code = ?")
            .params(patient, template).query(Integer.class).single();
    }
    static int audits(String action, String key) {
        return asApp().sql("SELECT count(*) FROM audit_event WHERE action = ? AND details->>'session' = ?")
            .params(action, key).query(Integer.class).single();
    }

    // ------------------------------------------------------------ EC-10

    @Test void ec10_twoDesksAtOnceNeverGetTheSameNumber() throws Exception {
        String key = session("Dr. Counter Race", "10:00", "13:00", true);
        List<String> people = new ArrayList<>();
        for (int i = 0; i < 20; i++) people.add(patient("Race Patient " + i));
        var pool = Executors.newFixedThreadPool(10);
        var go = new CountDownLatch(1);
        List<Future<Res>> results = new ArrayList<>();
        for (int i = 0; i < people.size(); i++) {
            String p = people.get(i), who = i % 2 == 0 ? "rita.reception" : "dev.doctor";
            results.add(pool.submit(() -> { go.await(); return send("POST", "/api/queue/tokens", who, Map.of("sessionKey", key, "patientId", p)); }));
        }
        go.countDown();
        Set<Integer> got = new TreeSet<>();
        for (var f : results) got.add(ok(f.get(30, TimeUnit.SECONDS)).body().get("number").asInt());
        pool.shutdown();
        assertThat(got).hasSize(20).containsExactlyElementsOf(Stream.iterate(1, n -> n + 1).limit(20).toList());
        assertThat(waiting(queue(key))).hasSize(20);
        assertThat(issue(key, people.getFirst()).raw()).contains("already-in-queue");
        // permissions: nurse and pharmacist cannot run the queue; the doctor can
        assertThat(send("POST", "/api/queue/tokens", "nina.nurse", Map.of("sessionKey", key, "patientId", people.getFirst())).status()).isEqualTo(403);
        assertThat(send("GET", "/api/queue?sessionKey=" + URLEncoder.encode(key, StandardCharsets.UTF_8), "pat.pharmacist", null).status()).isEqualTo(403);
    }

    // ------------------------------------------------------------ reception controls

    @Test void forwardBackJumpAndRestartNumberingAreAudited() throws Exception {
        String key = session("Dr. Controls", "10:00", "13:00", true);
        String a = patient("Anil Controls"), b = patient("Bhavna Controls"), c = patient("Chetan Controls"), d = patient("Dipa Controls");
        assertThat(List.of(token(key, a), token(key, b), token(key, c))).containsExactly(1, 2, 3);
        assertThat(action("back", key, Map.of()).raw()).contains("nothing-to-undo");

        var q = ok(action("next", key, Map.of())).body();                 // forward
        assertThat(serving(q)).isEqualTo(1);
        assertThat(waiting(q)).containsExactly(2, 3);
        q = ok(action("next", key, Map.of())).body();
        assertThat(serving(q)).isEqualTo(2);
        assertThat(q.get("doneCount").asInt()).isEqualTo(1);
        q = ok(action("back", key, Map.of())).body();                     // back: 2 returns to the front, 1 is called again
        assertThat(serving(q)).isEqualTo(1);
        assertThat(waiting(q)).containsExactly(2, 3);
        q = ok(action("jump", key, Map.of("number", 3))).body();          // jump to a token number
        assertThat(serving(q)).isEqualTo(3);
        assertThat(waiting(q)).containsExactly(2);
        assertThat(action("jump", key, Map.of("number", 1)).raw()).contains("token-not-waiting");
        assertThat(action("jump", key, Map.of("number", 77)).raw()).contains("token-not-found");

        q = ok(action("restart-numbering", key, Map.of("from", 50))).body();   // restart numbering from a chosen number
        assertThat(q.get("nextNumber").asInt()).isEqualTo(50);
        clock.advance(Duration.ofMinutes(1));
        assertThat(token(key, d)).isEqualTo(50);
        assertThat(action("restart-numbering", key, Map.of("from", 2)).raw()).contains("token-number-used");
        ok(action("restart-numbering", key, Map.of("from", 49)));
        String e = patient("Esha Controls"), f = patient("Farhan Controls");
        clock.advance(Duration.ofMinutes(1));
        assertThat(token(key, e)).isEqualTo(49);
        clock.advance(Duration.ofMinutes(1));
        assertThat(token(key, f)).as("50 is taken, so the count skips it").isEqualTo(51);

        // two desks: the second press with the old version is refused
        int version = queue(key).get("version").asInt();
        ok(post("/api/queue/next", Map.of("sessionKey", key, "version", version)));
        assertThat(post("/api/queue/next", Map.of("sessionKey", key, "version", version)).raw()).contains("queue-changed");

        // one place up or down, and cancel
        q = queue(key);
        assertThat(waiting(q)).containsExactly(50, 49, 51);
        q = ok(post("/api/queue/tokens/" + id(q, 51) + "/move", Map.of("direction", "UP"))).body();
        assertThat(waiting(q)).containsExactly(50, 51, 49);
        assertThat(post("/api/queue/tokens/" + id(q, 50) + "/move", Map.of("direction", "UP")).raw()).contains("cannot-move");
        q = ok(post("/api/queue/tokens/" + id(q, 50) + "/cancel", Map.of("reason", "Went home"))).body();
        assertThat(waiting(q)).containsExactly(51, 49);
        assertThat(q.get("finished").toString()).contains("Went home");

        for (String act : List.of("queue.next", "queue.back", "queue.jumped", "queue.numbering-restarted", "queue.reordered", "token.cancelled", "token.issued"))
            assertThat(audits(act, key)).as(act).isPositive();
    }

    // ------------------------------------------------------------ EC-12

    @Test void ec12_emergencyJumpsAndOnlyThoseMovedBackByTwoAreTold() throws Exception {
        String key = session("Dr. Emergency", "10:00", "13:00", true);
        clock.setIst(MON.atTime(10, 0));
        List<String> p = new ArrayList<>();
        for (int i = 0; i < 6; i++) { p.add(patient("Walkin Emergency " + i)); token(key, p.get(i)); }
        String e1 = patient("Emergency One"), e2 = patient("Emergency Two");
        var r = ok(post("/api/queue/tokens", Map.of("sessionKey", key, "patientId", e1, "emergency", true))).body();
        assertThat(r.get("kind").asString()).isEqualTo("EMERGENCY");
        assertThat(r.get("ahead").asInt()).isZero();
        var q = queue(key);
        assertThat(waiting(q)).containsExactly(7, 1, 2, 3, 4, 5, 6);
        for (String x : p) assertThat(messages(x, "opd.queue_position")).as("moved back by one: not told").isZero();
        ok(post("/api/queue/tokens", Map.of("sessionKey", key, "patientId", e2, "emergency", true)));
        q = queue(key);
        assertThat(waiting(q)).as("after the first emergency").containsExactly(7, 8, 1, 2, 3, 4, 5, 6);
        for (String x : p) assertThat(messages(x, "opd.queue_position")).as("moved back by two: told once").isEqualTo(1);
        assertThat(messages(e1, "opd.queue_position")).isZero();

        // turn near: told once on reaching 2 ahead; tokens 1 to 3 were that close on arrival, so they are not told
        clock.advance(Duration.ofMinutes(11));   // past the 10-minute limit after the position message (EC-65)
        ok(action("next", key, Map.of()));       // 7 called: 8, 1, 2, 3, 4 ...
        ok(action("next", key, Map.of()));       // 8 called: 1, 2, 3, 4 ...
        assertThat(messages(p.get(3), "opd.turn_near")).as("token 4: 3 ahead").isZero();
        ok(action("next", key, Map.of()));       // 1 called: 2, 3, 4 ...
        assertThat(messages(p.get(3), "opd.turn_near")).as("token 4: 2 ahead").isEqualTo(1);
        assertThat(messages(p.get(4), "opd.turn_near")).isZero();
        for (String x : List.of(p.get(0), p.get(1), p.get(2), e1, e2)) assertThat(messages(x, "opd.turn_near")).isZero();
        assertThat(audits("token.issued", key)).isEqualTo(8);
    }

    // ------------------------------------------------------------ EC-65 (DEV-028)

    @Test void ec65_atMostOneQueueMessagePerTenMinutesAndNearIsLateNotLost() throws Exception {
        // messages must really go out (a skipped one is no spam and does not count): pay for them in this test
        TestData.messageFallback(tx, jdbcApp, TestData.TENANT_A, "WHATSAPP_SMS");
        String key = session("Dr. Throttle", "10:00", "13:00", true);
        clock.setIst(MON.atTime(10, 0));
        List<String> p = new ArrayList<>();
        for (int i = 0; i < 6; i++) { p.add(patient("Throttle Walkin " + i)); token(key, p.get(i)); }
        for (int i = 0; i < 2; i++) ok(post("/api/queue/tokens", Map.of("sessionKey", key, "patientId", patient("Throttle Emergency " + i), "emergency", true)));
        for (String x : p) assertThat(messages(x, "opd.queue_position")).as("pushed back by two at 10:00").isEqualTo(1);

        clock.setIst(MON.atTime(10, 3));                   // two more emergencies inside the window: nobody is told again
        for (int i = 2; i < 4; i++) ok(post("/api/queue/tokens", Map.of("sessionKey", key, "patientId", patient("Throttle Emergency " + i), "emergency", true)));
        for (String x : p) assertThat(messages(x, "opd.queue_position")).isEqualTo(1);

        clock.setIst(MON.atTime(10, 5));                   // the line moves: token 4 reaches 1 ahead, but its near message waits
        for (int i = 0; i < 6; i++) ok(action("next", key, Map.of()));
        assertThat(waiting(queue(key))).containsExactly(3, 4, 5, 6);
        assertThat(messages(p.get(3), "opd.turn_near")).as("held back inside the window").isZero();

        clock.setIst(MON.atTime(10, 11));                  // the next change after the window sends it
        ok(action("next", key, Map.of()));
        assertThat(messages(p.get(3), "opd.turn_near")).isEqualTo(1);
        assertThat(messages(p.get(4), "opd.turn_near")).isEqualTo(1);
        ok(action("next", key, Map.of()));
        assertThat(messages(p.get(3), "opd.turn_near")).as("still only once").isEqualTo(1);

        // every phone: the queue messages (position and near) are at least 10 minutes apart
        for (String x : p) {
            List<Instant> times = asApp().sql("""
                    SELECT created_at FROM notification_message WHERE patient_id = ?::uuid AND throttle_group = 'opd-queue'
                       AND status <> 'skipped_throttled' ORDER BY created_at""").param(x)
                .query((rs, n) -> rs.getTimestamp(1).toInstant()).list();
            for (int i = 1; i < times.size(); i++)
                assertThat(Duration.between(times.get(i - 1), times.get(i))).isGreaterThanOrEqualTo(Duration.ofMinutes(10));
        }
    }

    // ------------------------------------------------------------ EC-13

    @Test void ec13_missedTurnIsPutBackAfterThreeThenSkippedThenNoShow() throws Exception {
        String key = session("Dr. Missed Turn", "10:00", "11:00", true);
        clock.setIst(MON.atTime(10, 0));
        for (int i = 0; i < 5; i++) token(key, patient("Missed Turn " + i));
        var q = ok(action("next", key, Map.of())).body();
        assertThat(serving(q)).isEqualTo(1);
        q = ok(post("/api/queue/tokens/" + id(q, 1) + "/skip", null)).body();
        assertThat(serving(q)).as("the next is called").isEqualTo(2);
        assertThat(waiting(q)).as("back after the next three (2, 3, 4)").containsExactly(3, 4, 1, 5);
        assertThat(q.get("waiting").get(2).get("recalled").asBoolean()).isTrue();
        ok(action("next", key, Map.of()));
        ok(action("next", key, Map.of()));
        q = ok(action("next", key, Map.of())).body();
        assertThat(serving(q)).isEqualTo(1);
        q = ok(post("/api/queue/tokens/" + id(q, 1) + "/skip", null)).body();        // missed again
        assertThat(serving(q)).isEqualTo(5);
        assertThat(q.get("skipped").get(0).get("number").asInt()).isEqualTo(1);
        q = ok(post("/api/queue/tokens/" + id(q, 1) + "/put-back", null)).body();    // turned up after all
        assertThat(waiting(q)).containsExactly(1);
        q = ok(action("next", key, Map.of())).body();
        q = ok(post("/api/queue/tokens/" + id(q, 1) + "/skip", null)).body();
        assertThat(q.get("skipped").get(0).get("status").asString()).isEqualTo("SKIPPED");
        assertThat(post("/api/queue/tokens/" + id(q, 2) + "/skip", null).raw()).contains("not-called");

        clock.setIst(MON.atTime(11, 1));                                              // the session is over
        q = queue(key);
        assertThat(q.get("skipped")).isEmpty();
        assertThat(q.get("finished").toString()).contains("NO_SHOW");
        assertThat(q.get("acceptingTokens").asBoolean()).isFalse();
        assertThat(q.get("closedReason").asString()).isEqualTo("session-ended");
        assertThat(audits("queue.skipped", key)).isEqualTo(3);
    }

    // ------------------------------------------------------------ EC-14 and EC-16

    @Test void ec14_onTimeBookedPatientIsPlacedBySlotLateOneAsWalkIn() throws Exception {
        String key = session("Dr. Booked Queue", "10:00", "12:00", true);
        String early = patient("Early Booked"), walk = patient("Walk In Booked Day"), late = patient("Late Booked");
        clock.setIst(MON.atTime(8, 0));
        String a1 = ok(post("/api/appointments", Map.of("sessionKey", key, "slotStart", MON + "T10:30", "patientId", early))).body().get("id").asString();
        String a2 = ok(post("/api/appointments", Map.of("sessionKey", key, "slotStart", MON + "T10:00", "patientId", late))).body().get("id").asString();
        clock.setIst(MON.atTime(10, 0));
        var arrived = ok(post("/api/appointments/" + a1 + "/check-in", null)).body();
        assertThat(arrived.get("tokenNumber").asInt()).isEqualTo(1);
        clock.setIst(MON.atTime(10, 5));
        token(key, walk);
        clock.setIst(MON.atTime(10, 20));                                             // 20 min after 10:00: late
        assertThat(ok(post("/api/appointments/" + a2 + "/check-in", null)).body().get("tokenNumber").asInt()).isEqualTo(3);
        var q = queue(key);
        assertThat(waiting(q)).as("walk-in 10:05, late patient 10:20, booked 10:30").containsExactly(2, 3, 1);
        assertThat(q.get("waiting").get(2).get("kind").asString()).isEqualTo("BOOKED");
        assertThat(q.get("waiting").get(1).get("kind").asString()).isEqualTo("WALK_IN");
    }

    @Test void ec16_nightClinicTokensBelongToTheDayItStarts() throws Exception {
        String key = session("Dr. Night Queue", "21:00", "01:00", true);
        clock.setIst(MON.atTime(17, 0));
        assertThat(issue(key, patient("Too Early Night")).raw()).contains("not-yet-open");
        clock.setIst(MON.atTime(23, 30));
        assertThat(token(key, patient("Night One"))).isEqualTo(1);
        clock.setIst(MON.plusDays(1).atTime(0, 30));                                  // after midnight
        assertThat(token(key, patient("Night Two"))).isEqualTo(2);
        var q = queue(key);
        assertThat(q.get("session").get("date").asString()).isEqualTo(MON.toString());
        assertThat(asApp().sql("SELECT DISTINCT session_date FROM queue_token WHERE session_key = ?").param(key)
            .query(LocalDate.class).list()).containsExactly(MON);
        clock.setIst(MON.plusDays(1).atTime(1, 0));
        assertThat(issue(key, patient("Night Late")).raw()).contains("session-ended");
    }

    // ------------------------------------------------------------ EC-11

    @Test void ec11_doctorLateTellsOnceAndAbsentDoctorsPatientsMoveTogether() throws Exception {
        String x = session("Dr. Absent Today", "10:00", "12:00", true);
        String y = session("Dr. Covering Today", "10:00", "10:30", true);              // three slots only
        String b1 = patient("Booked Absent One"), b2 = patient("Booked Absent Two"), yb = patient("Booked Covering");
        String w1 = patient("Walkin Absent One"), w2 = patient("Walkin Absent Two"), y1 = patient("Walkin Covering");
        clock.setIst(MON.atTime(8, 0));
        ok(post("/api/appointments", Map.of("sessionKey", x, "slotStart", MON + "T10:10", "patientId", b1)));
        ok(post("/api/appointments", Map.of("sessionKey", x, "slotStart", MON + "T11:00", "patientId", b2)));
        ok(post("/api/appointments", Map.of("sessionKey", y, "slotStart", MON + "T10:10", "patientId", yb)));
        clock.setIst(MON.atTime(9, 30));
        token(x, w1);
        token(x, w2);
        token(y, y1);

        // late: everyone waiting or booked is told once per notice
        var late = ok(post("/api/queue/late", Map.of("sessionKey", x, "minutes", 30))).body();
        assertThat(late.get("patientsTold").asInt()).isEqualTo(4);
        assertThat(late.get("queue").get("lateMinutes").asInt()).isEqualTo(30);
        for (String p : List.of(b1, b2, w1, w2)) assertThat(messages(p, "opd.doctor_late")).isEqualTo(1);
        assertThat(messages(yb, "opd.doctor_late")).isZero();

        // absent: the line and the appointments move to Dr. Covering
        assertThat(post("/api/queue/move-session", Map.of("sessionKey", x, "toSessionKey", x, "reason", "x")).raw()).contains("same-session");
        assertThat(send("POST", "/api/queue/move-session", "nina.nurse", Map.of("sessionKey", x, "toSessionKey", y, "reason", "x")).status()).isEqualTo(403);
        var moved = ok(post("/api/queue/move-session", Map.of("sessionKey", x, "toSessionKey", y, "reason", "Doctor unwell"))).body();
        assertThat(moved.get("tokensMoved").asInt()).isEqualTo(2);
        assertThat(moved.get("appointmentsMoved").asInt()).as("one free slot at 10:20").isEqualTo(1);
        assertThat(moved.get("waitlisted").asInt()).as("no slot left for the 11:00 patient").isEqualTo(1);
        assertThat(moved.get("patientsTold").asInt()).isEqualTo(4);
        assertThat(moved.get("queue").get("movedTo").asString()).isEqualTo(y);
        assertThat(moved.get("queue").get("movedToDoctor").asString()).isEqualTo("Dr. Covering Today");
        assertThat(moved.get("queue").get("acceptingTokens").asBoolean()).isFalse();
        for (String p : List.of(b1, b2, w1, w2))
            assertThat(messages(p, "opd.token_moved") + messages(p, "opd.appointment_moved") + messages(p, "opd.moved_waitlist"))
                .as("told exactly once").isEqualTo(1);
        assertThat(messages(w1, "opd.token_moved")).isEqualTo(1);
        assertThat(messages(b1, "opd.appointment_moved")).isEqualTo(1);
        assertThat(messages(b2, "opd.moved_waitlist")).isEqualTo(1);

        var qy = queue(y);
        assertThat(waiting(qy)).as("Covering's own walk-in, then the moved line in its order").containsExactly(1, 2, 3);
        assertThat(qy.get("waiting").get(1).get("patientName").asString()).isEqualTo("Walkin Absent One");
        var book = ok(send("GET", "/api/session-book?key=" + URLEncoder.encode(y, StandardCharsets.UTF_8), "rita.reception", null)).body();
        assertThat(book.get("appointments").toString()).contains("Booked Absent One").contains("MOVED").contains("10:20");
        assertThat(book.get("waitlist").toString()).contains("Booked Absent Two");
        assertThat(issue(x, patient("Too Late For Absent")).raw()).contains("queue-moved");
        assertThat(audits("queue.moved", x)).isEqualTo(1);
    }

    // ------------------------------------------------------------ live updates

    @Test void screensGetALiveEventAfterEveryChange() throws Exception {
        String key = session("Dr. Live Screen", "10:00", "13:00", true);
        String p = patient("Live Screen Patient");
        int before = queue(key).get("version").asInt();
        var lines = new LinkedBlockingQueue<String>();
        var req = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/queue/events?sessionKey=" + URLEncoder.encode(key, StandardCharsets.UTF_8)))
            .header("Authorization", "Bearer rita.reception").header("X-Facility-Id", A).header("Accept", "text/event-stream").GET().build();
        var stream = http.sendAsync(req, HttpResponse.BodyHandlers.ofLines());
        var resp = stream.get(10, TimeUnit.SECONDS);
        assertThat(resp.statusCode()).isEqualTo(200);
        assertThat(resp.headers().firstValue("Content-Type").orElse("")).startsWith("text/event-stream");
        Thread reader = Thread.ofVirtual().start(() -> resp.body().forEach(lines::add));
        assertThat(waitFor(lines, "\"version\":" + before)).isTrue();
        token(key, p);
        assertThat(waitFor(lines, "\"version\":" + (before + 1))).as("the change arrives live").isTrue();
        reader.interrupt();
        // someone without QUEUE_MANAGE cannot listen
        var denied = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/queue/events?sessionKey=" + URLEncoder.encode(key, StandardCharsets.UTF_8)))
            .header("Authorization", "Bearer pat.pharmacist").header("X-Facility-Id", A).GET().build(), HttpResponse.BodyHandlers.ofString());
        assertThat(denied.statusCode()).isEqualTo(403);
    }

    static boolean waitFor(BlockingQueue<String> lines, String text) throws InterruptedException {
        long end = System.currentTimeMillis() + 10_000;
        while (System.currentTimeMillis() < end) {
            String l = lines.poll(500, TimeUnit.MILLISECONDS);
            if (l != null && l.contains(text)) return true;
        }
        return false;
    }

    @Test void closedSessionsTakeNoTokens() throws Exception {
        String d = doctor("Dr. Leave Queue");
        String key = session(d, "10:00", "13:00");
        ok(send("POST", "/api/doctors/" + d + "/leave", "ajay.admin", Map.of("fromDate", MON.toString(), "toDate", MON.toString(),
            "reason", "Conference")));
        var q = queue(key);
        assertThat(q.get("acceptingTokens").asBoolean()).isFalse();
        assertThat(q.get("closedReason").asString()).isEqualTo("session-closed");
        assertThat(issue(key, patient("Leave Day Patient")).raw()).contains("session-closed");
    }
}
