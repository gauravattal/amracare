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

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DEV-026 done-when: EC-14 and EC-15 pass; reception can cancel (delete) any appointment with a reason, kept in the
 * history. Real HTTP and database; the clock is set by the test (TestClock). Every test adds its own doctor with a
 * Monday session at least a week ahead (MON) and its own patients.
 */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class AppointmentsIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired TestClock.Settable clock;
    @Autowired OfferTimer offerTimer;
    @Autowired NumberSeries numbers;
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
        clock.setIst(MON.atTime(8, 0));
    }
    @AfterEach void tearDown() { clock.reset(); }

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

    /** A doctor with a Monday session from..to (10-minute slots) at branch A; returns the session key for MON. */
    String session(String doctorName, String from, String to) throws Exception {
        var d = send("POST", "/api/doctors", "ajay.admin", Map.of("fullName", doctorName, "specialty", "General Medicine"));
        assertThat(d.status()).as(d.raw()).isEqualTo(201);
        var r = send("POST", "/api/schedule-rules", "ajay.admin", Map.of("doctorId", d.body().get("id").asString(), "facilityId", A,
            "weekday", 1, "start", from, "end", to, "slotMinutes", 10));
        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        return "R:" + r.body().get("id").asString() + ":" + MON;
    }
    String patient(String name) throws Exception {
        var r = post("/api/patients", Map.of("fullName", name, "sex", "FEMALE", "ageYears", 35,
            "phone", "98007" + String.format("%05d", ++phone), "confirmedNew", true));
        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        return r.body().get("id").asString();
    }
    Res book(String key, String time, String patient) throws Exception {
        return post("/api/appointments", Map.of("sessionKey", key, "slotStart", MON + "T" + time, "patientId", patient));
    }
    String booked(String key, String time, String patient) throws Exception {
        var r = book(key, time, patient);
        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        return r.body().get("id").asString();
    }
    JsonNode sessionBook(String key, boolean cancelled) throws Exception {
        var r = send("GET", "/api/session-book?key=" + URLEncoder.encode(key, StandardCharsets.UTF_8) + "&includeCancelled=" + cancelled,
            "rita.reception", null);
        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        return r.body();
    }
    static String slotState(JsonNode book, String time) {
        for (var s : book.get("slots")) if (s.get("start").asString().contains("T" + time)) return s.get("state").asString();
        return "none";
    }
    static String waitStatus(JsonNode book, String patient) {
        for (var w : book.get("waitlist")) if (w.get("patientId").asString().equals(patient)) return w.get("status").asString();
        return "none";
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

    // ------------------------------------------------------------ booking

    @Test void bookingRules() throws Exception {
        String key = session("Dr. Booking Rules", "10:00", "11:00");
        String p1 = patient("Asha Booker"), p2 = patient("Bina Booker");
        String id = booked(key, "10:00", p1);
        assertThat(messages(p1, "opd.appointment_booked")).as("desk booking: patient is there, no message (DEV-026A)").isZero();
        String byPhone = post("/api/appointments", Map.of("sessionKey", key, "slotStart", MON + "T10:20", "patientId", p2,
            "source", "PHONE")).body().get("id").asString();
        assertThat(messages(p2, "opd.appointment_booked")).as("phone booking tells the patient").isEqualTo(1);
        post("/api/appointments/" + byPhone + "/cancel", Map.of("reason", "Test", "tellPatient", false));
        assertThat(book(key, "10:00", p2).raw()).contains("slot-taken");
        assertThat(book(key, "10:10", p1).raw()).contains("already-booked");
        assertThat(book(key, "10:05", p2).raw()).contains("not-a-slot");
        assertThat(post("/api/appointments", Map.of("sessionKey", "R:" + UUID.randomUUID() + ":" + MON, "slotStart", MON + "T10:00",
            "patientId", p2)).raw()).contains("session-not-found");
        var b = sessionBook(key, false);
        assertThat(b.get("booked").asInt()).isEqualTo(1);
        assertThat(b.get("free").asInt()).isEqualTo(5);
        assertThat(slotState(b, "10:00")).isEqualTo("BOOKED");
        assertThat(b.get("appointments").get(0).get("patientName").asString()).isEqualTo("Asha Booker");
        assertThat(send("GET", "/api/patients/" + p1 + "/appointments", "rita.reception", null).body().get(0).get("id").asString()).isEqualTo(id);

        // permissions
        assertThat(send("POST", "/api/appointments", "nina.nurse", Map.of("sessionKey", key, "slotStart", MON + "T10:20", "patientId", p2)).status())
            .isEqualTo(403);
        assertThat(send("POST", "/api/appointments", "dev.doctor", Map.of("sessionKey", key, "slotStart", MON + "T10:20", "patientId", p2)).status())
            .isEqualTo(201);
        assertThat(send("GET", "/api/session-book?key=" + URLEncoder.encode(key, StandardCharsets.UTF_8), "pat.pharmacist", null).status())
            .isEqualTo(403);

        // the past, and a closed session
        clock.setIst(MON.atTime(10, 35));
        assertThat(book(key, "10:30", p2).raw()).contains("slot-in-past");
        assertThat(slotState(sessionBook(key, false), "10:30")).isEqualTo("PAST");
    }

    @Test void twoDesksBookingTheSameSlotAtOnce() throws Exception {
        String key = session("Dr. Same Moment", "10:00", "11:00");
        String p1 = patient("Chitra Race"), p2 = patient("Deepa Race");
        var pool = Executors.newFixedThreadPool(2);
        var go = new CountDownLatch(1);
        var a = pool.submit(() -> { go.await(); return book(key, "10:40", p1); });
        var b = pool.submit(() -> { go.await(); return book(key, "10:40", p2); });
        go.countDown();
        var results = List.of(a.get(20, TimeUnit.SECONDS), b.get(20, TimeUnit.SECONDS));
        pool.shutdown();
        assertThat(results).extracting(Res::status).containsExactlyInAnyOrder(201, 422);
        assertThat(results.stream().filter(r -> r.status() == 422).findFirst().get().raw()).contains("slot-taken");
    }

    @Test void closedSessionsCannotBeBooked() throws Exception {
        String key = session("Dr. On Leave Soon", "10:00", "11:00");
        String doctor = send("GET", "/api/doctors", "rita.reception", null).body().valueStream()
            .filter(d -> d.get("fullName").asString().equals("Dr. On Leave Soon")).findFirst().get().get("id").asString();
        var leave = send("POST", "/api/doctors/" + doctor + "/leave", "ajay.admin",
            Map.of("fromDate", MON.toString(), "toDate", MON.toString(), "reason", "Conference"));
        assertThat(leave.status()).as(leave.raw()).isEqualTo(201);
        assertThat(book(key, "10:00", patient("Esha Closed")).raw()).contains("session-closed").contains("Conference");
    }

    // ------------------------------------------------------------ cancel = delete, kept in history

    @Test void cancelIsDeleteKeptInHistory() throws Exception {
        String key = session("Dr. Cancel History", "10:00", "11:00");
        String p = patient("Farida Cancel");
        String id = booked(key, "10:10", p);
        assertThat(post("/api/appointments/" + id + "/cancel", Map.of()).status()).isEqualTo(400);   // a reason is required
        var c = post("/api/appointments/" + id + "/cancel", Map.of("reason", "Patient going out of town"));
        assertThat(c.status()).as(c.raw()).isEqualTo(200);
        assertThat(c.body().get("status").asString()).isEqualTo("CANCELLED");
        assertThat(messages(p, "opd.appointment_cancelled")).isEqualTo(1);

        var b = sessionBook(key, false);
        assertThat(b.get("appointments")).isEmpty();                     // gone from the list
        assertThat(slotState(b, "10:10")).isEqualTo("FREE");
        var history = sessionBook(key, true).get("appointments").get(0);
        assertThat(history.get("status").asString()).isEqualTo("CANCELLED");
        assertThat(history.get("cancelReason").asString()).isEqualTo("Patient going out of town");
        assertThat(post("/api/appointments/" + id + "/cancel", Map.of("reason", "again")).raw()).contains("already-cancelled");

        // no message when the desk unticks "tell the patient"; the patient can book again
        String again = booked(key, "10:20", p);
        post("/api/appointments/" + again + "/cancel", Map.of("reason", "Booked by mistake", "tellPatient", false));
        assertThat(messages(p, "opd.appointment_cancelled")).isEqualTo(1);
        assertThat(asApp().sql("SELECT count(*) FROM appointment WHERE patient_id = ?::uuid").param(p).query(Integer.class).single()).isEqualTo(2);
        assertThat(asApp().sql("SELECT count(*) FROM audit_event WHERE entity_id = ?::uuid AND action = 'appointment.cancelled'")
            .param(id).query(Integer.class).single()).isEqualTo(1);
    }

    // ------------------------------------------------------------ EC-14 arrival and grace

    @Test void ec14_onTimeKeepsTheSlotLateJoinsWalkIns() throws Exception {
        String key = session("Dr. Grace Minutes", "10:00", "11:00");
        String early = booked(key, "10:00", patient("Gauri Early"));
        String late = booked(key, "10:10", patient("Hema Late"));
        String other = booked(key, "10:20", patient("Ira Other"));

        clock.setIst(MON.minusDays(1).atTime(10, 0));
        assertThat(post("/api/appointments/" + early + "/check-in", null).raw()).contains("not-today");

        clock.setIst(MON.atTime(10, 15));                                // 15 minutes after the 10:00 slot: still on time
        var a = post("/api/appointments/" + early + "/check-in", null);
        assertThat(a.status()).as(a.raw()).isEqualTo(200);
        assertThat(a.body().get("arrivedOnTime").asBoolean()).isTrue();
        assertThat(a.body().get("joinsAs").asString()).isEqualTo("BOOKED");
        assertThat(post("/api/appointments/" + early + "/check-in", null).raw()).contains("already-arrived");

        clock.setIst(MON.atTime(10, 25, 1));                             // 15 min 1 s after 10:10: late
        var b = post("/api/appointments/" + late + "/check-in", null);
        assertThat(b.body().get("arrivedOnTime").asBoolean()).isFalse();
        assertThat(b.body().get("joinsAs").asString()).isEqualTo("WALK_IN");

        clock.setIst(MON.atTime(9, 40));                                 // early is on time
        assertThat(post("/api/appointments/" + other + "/check-in", null).body().get("joinsAs").asString()).isEqualTo("BOOKED");
        assertThat(sessionBook(key, false).get("graceMinutes").asInt()).isEqualTo(15);
    }

    // ------------------------------------------------------------ EC-15 waitlist offers

    @Test void ec15_freedSlotIsOfferedToOneWaitingPatientAtATime() throws Exception {
        String key = session("Dr. Waitlist", "10:00", "10:30");          // three slots
        String p1 = patient("Jaya One"), p2 = patient("Kavita Two"), p3 = patient("Lata Three");
        String w1 = patient("Meera Wait"), w2 = patient("Nisha Wait"), w3 = patient("Ojas Wait");
        booked(key, "10:00", p1);
        String a2 = booked(key, "10:10", p2);
        assertThat(post("/api/waitlist", Map.of("sessionKey", key, "patientId", w1)).raw()).contains("slot-available");
        String a3 = booked(key, "10:20", p3);
        assertThat(sessionBook(key, false).get("full").asBoolean()).isTrue();

        String e1 = post("/api/waitlist", Map.of("sessionKey", key, "patientId", w1)).body().get("id").asString();
        String e2 = post("/api/waitlist", Map.of("sessionKey", key, "patientId", w2)).body().get("id").asString();
        String e3 = post("/api/waitlist", Map.of("sessionKey", key, "patientId", w3)).body().get("id").asString();
        assertThat(post("/api/waitlist", Map.of("sessionKey", key, "patientId", w1)).raw()).contains("already-waiting");
        assertThat(post("/api/waitlist", Map.of("sessionKey", key, "patientId", p1)).raw()).contains("already-booked");

        // a cancellation frees 10:10: the first waiting patient gets it for 10 minutes, and is told
        post("/api/appointments/" + a2 + "/cancel", Map.of("reason", "Cannot come"));
        var b = sessionBook(key, false);
        assertThat(waitStatus(b, w1)).isEqualTo("OFFERED");
        assertThat(waitStatus(b, w2)).isEqualTo("WAITING");
        assertThat(slotState(b, "10:10")).isEqualTo("HELD");
        assertThat(messages(w1, "opd.slot_offered")).isEqualTo(1);
        assertThat(book(key, "10:10", patient("Pooja Jumper")).raw()).contains("slot-held");   // nobody else takes a held slot

        // no answer in 10 minutes: the offer passes to the next patient (the minute job)
        clock.advance(Duration.ofMinutes(10).plusSeconds(1));
        offerTimer.sweep();
        b = sessionBook(key, false);
        assertThat(waitStatus(b, w1)).isEqualTo("EXPIRED");
        assertThat(waitStatus(b, w2)).isEqualTo("OFFERED");
        assertThat(b.get("waitlist").valueStream().filter(w -> w.get("status").asString().equals("OFFERED")).count()).isEqualTo(1);
        assertThat(post("/api/waitlist/" + e1 + "/accept", null).raw()).contains("offer-expired");

        // the second patient takes it: booked from the waitlist
        var ok = post("/api/waitlist/" + e2 + "/accept", null);
        assertThat(ok.status()).as(ok.raw()).isEqualTo(200);
        assertThat(ok.body().get("status").asString()).isEqualTo("BOOKED");
        b = sessionBook(key, false);
        assertThat(slotState(b, "10:10")).isEqualTo("BOOKED");
        assertThat(b.get("appointments").valueStream().filter(x -> x.get("patientId").asString().equals(w2)).findFirst().get()
            .get("source").asString()).isEqualTo("WAITLIST");

        // another cancellation: the third patient is offered 10:20, declines, nobody is left: the slot is free
        post("/api/appointments/" + a3 + "/cancel", Map.of("reason", "Feeling better"));
        assertThat(waitStatus(sessionBook(key, false), w3)).isEqualTo("OFFERED");
        assertThat(post("/api/waitlist/" + e3 + "/decline", null).body().get("status").asString()).isEqualTo("DECLINED");
        assertThat(slotState(sessionBook(key, false), "10:20")).isEqualTo("FREE");
        assertThat(asApp().sql("SELECT count(*) FROM waitlist_offer_timer WHERE entry_id IN (?::uuid, ?::uuid, ?::uuid) AND NOT done")
            .params(e1, e2, e3).query(Integer.class).single()).isZero();
    }

    @Test void ec15_offersAreMadeOnlyForFutureSlotsAndOfferMayBeRemoved() throws Exception {
        String key = session("Dr. Past Offers", "10:00", "10:20");        // two slots
        String a1 = booked(key, "10:00", patient("Qamar One"));
        booked(key, "10:10", patient("Rani Two"));
        String w1 = patient("Sara Wait"), w2 = patient("Tara Wait");
        String e1 = post("/api/waitlist", Map.of("sessionKey", key, "patientId", w1)).body().get("id").asString();
        post("/api/waitlist", Map.of("sessionKey", key, "patientId", w2));

        clock.setIst(MON.atTime(10, 5));                                  // the 10:00 slot has passed
        post("/api/appointments/" + a1 + "/cancel", Map.of("reason", "No-show phoned late"));
        assertThat(waitStatus(sessionBook(key, false), w1)).isEqualTo("WAITING");

        // the waiting patient leaves: taken off the list with a reason
        var r = post("/api/waitlist/" + e1 + "/remove", Map.of("reason", "Went to another doctor"));
        assertThat(r.body().get("status").asString()).isEqualTo("REMOVED");
        assertThat(sessionBook(key, false).get("waitlist").valueStream()
            .filter(w -> w.get("patientId").asString().equals(w2)).findFirst().get().get("position").asInt()).isEqualTo(1);
    }
}
