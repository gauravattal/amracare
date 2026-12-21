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
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DEV-047 (handbook 9ad): the patient pages without an app. The live token status behind the token message's link,
 * and booking on a branch's public link confirmed by a code sent to the mobile. Small plain HTML with no scripts.
 */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class PatientWebIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired TestClock.Settable clock;
    @Autowired NumberSeries numbers;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcClient jdbc;
    final HttpClient http = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    static final LocalDate MON = LocalDate.now(ZoneId.of("Asia/Kolkata")).with(java.time.temporal.TemporalAdjusters.next(DayOfWeek.MONDAY)).plusWeeks(2);
    static final String A = TestData.FACILITY_A.toString();
    static int phone = 0;
    final String run = UUID.randomUUID().toString().substring(0, 5).replaceAll("[0-9]", "x");

    @BeforeEach void setUp() {
        TestData.ensureSeeded();
        for (var s : Map.of("mrn", "TA1", "mrn-temp", "TT1").entrySet()) {
            try { numbers.configure(TestData.TENANT_A, TestData.FACILITY_A, s.getKey(), s.getValue()); }
            catch (UserError e) { if (!e.code().equals("series-exists")) throw e; }
        }
        clock.setIst(MON.atTime(8, 30));
    }
    @AfterEach void tearDown() { clock.reset(); }

    record Res(int status, JsonNode body, String raw, HttpHeaders headers) {}
    Res send(String method, String path, String token, Object body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "application/json").header("X-Facility-Id", A);
        if (token != null) b.header("Authorization", "Bearer " + token);
        if (!method.equals("GET")) b.header("Idempotency-Key", "k-" + UUID.randomUUID());
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        var r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        boolean isJson = r.headers().firstValue("Content-Type").orElse("").contains("json");
        return new Res(r.statusCode(), isJson && !r.body().isBlank() ? json.readTree(r.body()) : null, r.body(), r.headers());
    }
    /** A page as a patient's phone gets it: no token, no cookies. */
    Res page(String path) throws Exception {
        var r = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET().build(), HttpResponse.BodyHandlers.ofString());
        return new Res(r.statusCode(), null, r.body(), r.headers());
    }
    Res form(String path, Map<String, String> fields) throws Exception {
        String body = String.join("&", fields.entrySet().stream().map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8)).toList());
        var r = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
        return new Res(r.statusCode(), null, r.body(), r.headers());
    }
    Res ok(Res r) { assertThat(r.status()).as(r.raw()).isBetween(200, 201); return r; }

    String doctor(String name) throws Exception { return ok(send("POST", "/api/doctors", "ajay.admin", Map.of("fullName", name, "specialty", "General Medicine"))).body().get("id").asString(); }
    String session(String doctorId) throws Exception {
        var r = ok(send("POST", "/api/schedule-rules", "ajay.admin", Map.of("doctorId", doctorId, "facilityId", A, "weekday", 1, "start", "09:00", "end", "13:00", "slotMinutes", 10)));
        return "R:" + r.body().get("id").asString() + ":" + MON;
    }
    String phone10() { return "98072" + String.format("%05d", (System.nanoTime() / 1000 + ++phone) % 100000); }
    String patient(String name, String phone10) throws Exception {
        return ok(send("POST", "/api/patients", "rita.reception", Map.of("fullName", name, "sex", "MALE", "ageYears", 40, "phone", phone10, "confirmedNew", true)))
            .body().get("id").asString();
    }
    /** The last message of a template to a phone (the test reads what the patient would receive). */
    String param(String template, String phone10, String key) {
        return tx.execute(s -> {
            jdbc.sql("SELECT set_config('app.tenant_id', ?, true)").param(TestData.TENANT_A.toString()).query(String.class).single();
            return jdbc.sql("SELECT params->>'" + key + "' FROM notification_message WHERE template_code = ? AND phone = ? ORDER BY created_at DESC LIMIT 1")
                .params(template, "+91" + phone10).query(String.class).single();
        });
    }
    /** The code sent for one booking (its message's dedup key). */
    String codeFor(String booking) {
        return tx.execute(s -> {
            jdbc.sql("SELECT set_config('app.tenant_id', ?, true)").param(TestData.TENANT_A.toString()).query(String.class).single();
            return jdbc.sql("SELECT params->>'code' FROM notification_message WHERE dedup_key = ?").param("booking-code:" + booking).query(String.class).single();
        });
    }
    static String path(String url) { return URI.create(url).getPath(); }
    static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }

    @Test void theTokenMessageLinksToALiveStatusPage() throws Exception {
        String key = session(doctor("Dr. Live " + run));
        String p1 = phone10(), p2 = phone10();
        String a = patient("Live First " + run, p1), b = patient("Live Second " + run, p2);
        clock.setIst(MON.atTime(9, 0));
        int n1 = ok(send("POST", "/api/queue/tokens", "rita.reception", Map.of("sessionKey", key, "patientId", a))).body().get("number").asInt();
        int n2 = ok(send("POST", "/api/queue/tokens", "rita.reception", Map.of("sessionKey", key, "patientId", b))).body().get("number").asInt();
        String link1 = param("opd.token_live", p1, "link"), link2 = param("opd.token_live", p2, "link");
        assertThat(link1).matches("http://localhost:5173/api/t/[A-Za-z0-9_-]{22}");
        assertThat(param("opd.token_live", p1, "token")).isEqualTo(String.valueOf(n1));

        var first = page(path(link1));
        assertThat(first.status()).isEqualTo(200);
        assertThat(first.raw()).contains("<html lang=\"mr\"").contains("टोकन").contains(">" + n1 + "<")
            .contains("<strong>Dr. Live " + run + "</strong> यांच्याकडे").contains("पुढचा नंबर तुमचा आहे")                                            // next in line, in her language
            .contains("http-equiv=\"refresh\" content=\"30\"").doesNotContain("<script").doesNotContain("Live First");   // no names on the page
        assertThat(first.raw().getBytes(StandardCharsets.UTF_8).length).isLessThan(8 * 1024);
        assertThat(first.headers().firstValue("Content-Security-Policy").orElse("")).contains("default-src 'none'");
        assertThat(first.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        assertThat(first.headers().firstValue("Referrer-Policy").orElse("")).isEqualTo("no-referrer");

        var second = page(path(link2) + "?lang=en");
        assertThat(second.raw()).contains("<html lang=\"en\"").contains("Please wait.").contains("Patients before you: <strong>1</strong>")
            .contains("Nobody yet");

        // the doctor calls the first token
        int version = ok(send("GET", "/api/queue?sessionKey=" + enc(key), "rita.reception", null)).body().get("version").asInt();
        ok(send("POST", "/api/queue/next", "rita.reception", Map.of("sessionKey", key, "version", version)));
        assertThat(page(path(link1) + "?lang=en").raw()).contains("It is your turn now. Please go in.");
        assertThat(page(path(link2) + "?lang=hi").raw()).contains("अगली बारी आपकी है").contains("अभी डॉक्टर के पास").contains(">" + n1 + "<");

        // done: the page stops refreshing itself
        version = ok(send("GET", "/api/queue?sessionKey=" + enc(key), "rita.reception", null)).body().get("version").asInt();
        ok(send("POST", "/api/queue/next", "rita.reception", Map.of("sessionKey", key, "version", version)));
        var done = page(path(link1) + "?lang=en");
        assertThat(done.raw()).contains("Your visit is done.").doesNotContain("http-equiv=\"refresh\"");
        assertThat(n2).isEqualTo(n1 + 1);

        // a wrong code, a made-up one, and an expired one are plain 404s
        assertThat(page("/api/t/short").status()).isEqualTo(404);
        assertThat(page("/api/t/" + "A".repeat(22)).status()).isEqualTo(404);
        clock.setIst(MON.plusDays(3).atTime(9, 0));
        assertThat(page(path(link2)).status()).isEqualTo(404);
    }

    String bookingLink() throws Exception {
        assertThat(send("POST", "/api/booking-links", "rita.reception", Map.of("name", "Poster")).status()).isEqualTo(403);
        var r = ok(send("POST", "/api/booking-links", "ajay.admin", Map.of("name", "Poster at the gate " + run))).body();
        assertThat(r.get("url").asString()).matches("http://localhost:5173/api/book/[A-Za-z0-9_-]{16}");
        return path(r.get("url").asString());
    }
    static String hiddenBooking(String html) {
        var m = Pattern.compile("name=\"booking\" value=\"([0-9a-f-]{36})\"").matcher(html);
        assertThat(m.find()).as(html).isTrue();
        return m.group(1);
    }

    @Test void aPatientBooksOnTheLinkWithACodeSentToTheirMobile() throws Exception {
        String doctor = "Dr. Book " + run;
        String key = session(doctor(doctor));
        String link = bookingLink();
        var home = page(link + "?lang=en");
        assertThat(home.status()).isEqualTo(200);
        assertThat(home.raw()).contains("Book an appointment").contains(doctor).contains("24 times free").doesNotContain("<script");
        assertThat(home.raw().getBytes(StandardCharsets.UTF_8).length).isLessThan(16 * 1024);

        var slots = page(link + "?lang=en&session=" + enc(key));
        assertThat(slots.raw()).contains("Choose a time").contains("9:00 AM").contains("12:50 PM");
        String slot = MON + "T09:30";
        var details = page(link + "?lang=en&session=" + enc(key) + "&slot=" + enc(slot));
        assertThat(details.raw()).contains("9:30 AM · Your details").contains("method=\"post\"").contains("name=\"phone\"");

        String p10 = phone10(), name = "Web Patient " + run;
        Map<String, String> f = new HashMap<>(Map.of("session", key, "slot", slot, "name", name, "phone", "12345", "age", "34", "sex", "FEMALE", "lang", "en"));
        var bad = form(link + "/start", f);
        assertThat(bad.status()).isEqualTo(422);
        assertThat(bad.raw()).contains("Write a 10-digit mobile number.").contains("value=\"" + name + "\"");   // the form keeps what was typed
        f.put("phone", p10.substring(0, 5) + " " + p10.substring(5));
        var started = ok(form(link + "/start", f));
        assertThat(started.raw()).contains("Enter the 6-digit code sent to +91 •••••• " + p10.substring(6));
        String booking = hiddenBooking(started.raw());
        String code = codeFor(booking);
        assertThat(code).matches("\\d{6}");

        var wrong = form(link + "/confirm", Map.of("booking", booking, "code", code.equals("000000") ? "111111" : "000000", "lang", "en"));
        assertThat(wrong.status()).isEqualTo(422);
        assertThat(wrong.raw()).contains("That code is not right.");
        var booked = ok(form(link + "/confirm", Map.of("booking", booking, "code", code, "lang", "en")));
        assertThat(booked.raw()).contains("Booked").contains(name + ", your appointment is booked.").contains("9:30 AM").contains(doctor);
        assertThat(form(link + "/confirm", Map.of("booking", booking, "code", code, "lang", "en")).raw()).contains("already finished");

        // the desk sees the booking: source WEB, a new patient registered at the branch, audited as the system
        var book = ok(send("GET", "/api/session-book?key=" + enc(key), "rita.reception", null)).body();
        JsonNode appt = null;
        for (var x : book.get("appointments")) if (x.get("patientName").asString().equals(name)) appt = x;
        assertThat(appt).isNotNull();
        assertThat(appt.get("source").asString()).isEqualTo("WEB");
        assertThat(appt.get("slotStart").asString()).startsWith(slot);
        String apptId = appt.get("id").asString();
        String actor = tx.execute(s -> {
            jdbc.sql("SELECT set_config('app.tenant_id', ?, true)").param(TestData.TENANT_A.toString()).query(String.class).single();
            return jdbc.sql("SELECT actor_id FROM audit_event WHERE action = 'appointment.booked' AND entity_id = ?").param(UUID.fromString(apptId)).query(String.class).single();
        });
        assertThat(actor).isEqualTo("system:web-booking");
        assertThat(param("opd.appointment_booked", p10, "time")).isNotBlank();       // and the patient is told

        // the same person again in that session: matched to her record, refused as already booked
        String slot2 = MON + "T10:00";
        f.put("slot", slot2);
        String b2 = hiddenBooking(ok(form(link + "/start", f)).raw());
        var again = form(link + "/confirm", Map.of("booking", b2, "code", codeFor(b2), "lang", "en"));
        assertThat(again.raw()).contains("already has an appointment in that session");

        // three codes an hour per number
        String b3 = hiddenBooking(ok(form(link + "/start", f)).raw());
        assertThat(b3).isNotBlank();
        assertThat(form(link + "/start", f).raw()).contains("Too many codes for this number.");
    }

    @Test void aSlotTakenMeanwhileOrTooManyWrongCodesEndsTheBooking() throws Exception {
        String key = session(doctor("Dr. Race " + run));
        String link = bookingLink();
        String slot = MON + "T11:00";
        String p10 = phone10();
        var f = Map.of("session", key, "slot", slot, "name", "Race Patient " + run, "phone", p10, "age", "8", "sex", "MALE", "lang", "mr");
        String booking = hiddenBooking(ok(form(link + "/start", f)).raw());
        // reception books that slot for someone else before she enters the code
        String other = patient("Desk Patient " + run, phone10());
        ok(send("POST", "/api/appointments", "rita.reception", Map.of("sessionKey", key, "slotStart", slot, "patientId", other)));
        var lost = form(link + "/confirm", Map.of("booking", booking, "code", codeFor(booking), "lang", "en"));
        assertThat(lost.status()).isEqualTo(422);
        assertThat(lost.raw()).contains("Someone just booked that time.");
        Long registered = tx.execute(s -> {
            jdbc.sql("SELECT set_config('app.tenant_id', ?, true)").param(TestData.TENANT_A.toString()).query(String.class).single();
            return jdbc.sql("SELECT count(*) FROM patient WHERE full_name = ?").param("Race Patient " + run).query(Long.class).single();
        });
        assertThat(registered).isZero();                                                   // nothing was registered
        // the taken slot is no longer offered
        assertThat(page(link + "?lang=en&session=" + enc(key)).raw()).doesNotContain(">11:00 AM<");

        // five wrong codes end it
        var f2 = new HashMap<>(f); f2.put("slot", MON + "T11:10"); f2.put("phone", phone10());
        String b2 = hiddenBooking(ok(form(link + "/start", f2)).raw());
        Res r = null;
        for (int i = 0; i < 5; i++) r = form(link + "/confirm", Map.of("booking", b2, "code", "99999" + i, "lang", "en"));
        assertThat(r.raw()).contains("Too many wrong codes.");

        // a code older than 10 minutes has expired
        var f3 = new HashMap<>(f); f3.put("slot", MON + "T11:20"); f3.put("phone", phone10());
        String b3 = hiddenBooking(ok(form(link + "/start", f3)).raw());
        String c3 = codeFor(b3);
        clock.advance(Duration.ofMinutes(11));
        assertThat(form(link + "/confirm", Map.of("booking", b3, "code", c3, "lang", "en")).raw()).contains("The code has expired.");

        // a stopped link closes its pages at once
        String id = null;
        for (var l : ok(send("GET", "/api/booking-links", "ajay.admin", null)).body())
            if (l.get("name").asString().equals("Poster at the gate " + run)) id = l.get("id").asString();
        ok(send("POST", "/api/booking-links/" + id + "/revoke", "ajay.admin", null));
        assertThat(page(link).status()).isEqualTo(404);
        assertThat(page("/api/book/" + "B".repeat(16)).status()).isEqualTo(404);
    }
}
