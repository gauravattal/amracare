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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DEV-028 waiting-room displays: admins create a secret link for their branch; a TV opens it without signing in and
 * sees token numbers (never names) for the sessions running now; a revoked or wrong link is 404.
 */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class DisplayIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired TestClock.Settable clock;
    @Autowired NumberSeries numbers;
    final HttpClient http = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    static final LocalDate MON = LocalDate.now(ZoneId.of("Asia/Kolkata"))
        .with(java.time.temporal.TemporalAdjusters.next(DayOfWeek.MONDAY)).plusWeeks(2);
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

    record Res(int status, JsonNode body, String raw, HttpHeaders headers) {}
    Res send(String method, String path, String token, Object body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "application/json");
        if (token != null) b.header("Authorization", "Bearer " + token).header("X-Facility-Id", A);
        if (!method.equals("GET")) b.header("Idempotency-Key", "k-" + UUID.randomUUID());
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        var r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        return new Res(r.statusCode(), r.body().isBlank() ? null : json.readTree(r.body()), r.body(), r.headers());
    }
    Res ok(Res r) { assertThat(r.status()).as(r.raw()).isBetween(200, 201); return r; }
    Res board(String code) throws Exception { return send("GET", "/api/display/" + code, null, null); }

    String session(String doctorName, String from, String to) throws Exception {
        var d = ok(send("POST", "/api/doctors", "ajay.admin", Map.of("fullName", doctorName, "specialty", "Paediatrics")));
        var r = ok(send("POST", "/api/schedule-rules", "ajay.admin", Map.of("doctorId", d.body().get("id").asString(), "facilityId", A,
            "weekday", 1, "start", from, "end", to, "slotMinutes", 10, "room", "Room 4")));
        return "R:" + r.body().get("id").asString() + ":" + MON;
    }
    String patient(String name) throws Exception {
        return ok(send("POST", "/api/patients", "rita.reception", Map.of("fullName", name, "sex", "FEMALE", "ageYears", 30,
            "phone", "98009" + String.format("%05d", ++phone), "confirmedNew", true))).body().get("id").asString();
    }
    JsonNode line(JsonNode board, String doctor) {
        for (var l : board.get("lines")) if (l.get("doctorName").asString().equals(doctor)) return l;
        return null;
    }

    @Test void aDisplayShowsNumbersOnlyForSessionsRunningNow() throws Exception {
        String key = session("Dr. Display Board", "10:00", "12:00");
        session("Dr. Display Evening", "17:00", "19:00");
        assertThat(send("POST", "/api/displays", "rita.reception", Map.of("name", "Hall TV", "language", "mr")).status()).isEqualTo(403);
        var created = ok(send("POST", "/api/displays", "ajay.admin", Map.of("name", "Hall TV", "language", "mr"))).body();
        String code = created.get("code").asString();
        assertThat(code).matches("[A-Za-z0-9_-]{43}");
        assertThat(created.get("display").get("facilityId").asString()).isEqualTo(A);
        assertThat(created.get("display").toString()).doesNotContain(code);
        assertThat(ok(send("GET", "/api/displays", "omkar.owner", null)).raw()).contains("Hall TV").doesNotContain(code);

        clock.setIst(MON.atTime(8, 30));                                    // more than an hour before: not shown yet
        var b = ok(board(code));
        assertThat(b.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        assertThat(b.body().get("language").asString()).isEqualTo("mr");
        assertThat(line(b.body(), "Dr. Display Board")).isNull();

        clock.setIst(MON.atTime(10, 0));
        for (String n : List.of("Ira Display", "Om Display", "Tara Display"))
            ok(send("POST", "/api/queue/tokens", "rita.reception", Map.of("sessionKey", key, "patientId", patient(n))));
        int version = ok(send("GET", "/api/queue?sessionKey=" + URLEncoder.encode(key, StandardCharsets.UTF_8), "rita.reception", null)).body().get("version").asInt();
        ok(send("POST", "/api/queue/next", "rita.reception", Map.of("sessionKey", key, "version", version)));
        b = ok(board(code));
        JsonNode l = line(b.body(), "Dr. Display Board");
        assertThat(l.get("nowServing").asInt()).isEqualTo(1);
        assertThat(l.get("next").toString()).isEqualTo("[2,3]");
        assertThat(l.get("room").asString()).isEqualTo("Room 4");
        assertThat(l.get("calledAt").isNull()).isFalse();
        assertThat(b.raw()).doesNotContain("Ira Display").doesNotContain("Om Display").doesNotContain("98009");
        assertThat(line(b.body(), "Dr. Display Evening")).as("evening session not yet").isNull();
        assertThat(ok(send("GET", "/api/displays", "ajay.admin", null)).raw()).contains("lastSeenAt");

        // revoked: gone at once
        String id = created.get("display").get("id").asString();
        assertThat(send("POST", "/api/displays/" + id + "/revoke", "rita.reception", null).status()).isEqualTo(403);
        ok(send("POST", "/api/displays/" + id + "/revoke", "ajay.admin", null));
        assertThat(board(code).status()).isEqualTo(404);
    }

    @Test void wrongOrMalformedLinksLearnNothing() throws Exception {
        assertThat(board("not-a-code").status()).isEqualTo(404);
        assertThat(board("A".repeat(43)).status()).isEqualTo(404);
        assertThat(board("A".repeat(43)).raw()).doesNotContain("display");
    }
}
