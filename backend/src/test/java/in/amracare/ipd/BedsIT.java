package in.amracare.ipd;

import in.amracare.support.DatabaseIT;
import in.amracare.support.TestClock;
import in.amracare.support.TestData;
import in.amracare.support.TestTokens;
import in.amracare.tenancy.TenantScope;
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
import java.net.http.*;
import java.time.*;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/** DEV-050 done-when: the bed board shows occupied, discharge-due, cleaning and free beds (and blocked ones). */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class BedsIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired TestClock.Settable clock;
    @Autowired JdbcClient jdbc;
    @Autowired TransactionTemplate tx;
    final HttpClient http = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    static final String A = TestData.FACILITY_A.toString();
    final String run = UUID.randomUUID().toString().substring(0, 6).toUpperCase(Locale.ROOT);

    @BeforeEach void setUp() { TestData.ensureSeeded(); clock.setIst(LocalDateTime.of(2027, 2, 15, 10, 0)); }
    @AfterEach void tearDown() { clock.reset(); }

    record Res(int status, JsonNode body, String raw) {}
    Res send(String method, String path, String token, Object body) throws Exception { return send(method, path, token, body, A); }
    Res send(String method, String path, String token, Object body, String facility) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Authorization", "Bearer " + token).header("Content-Type", "application/json").header("X-Facility-Id", facility);
        if (!method.equals("GET")) b.header("Idempotency-Key", "k-" + UUID.randomUUID());
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        var r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        return new Res(r.statusCode(), r.body().isBlank() ? null : json.readTree(r.body()), r.body());
    }
    Res ok(Res r) { assertThat(r.status()).as(r.raw()).isBetween(200, 204); return r; }

    String charge(String code, String kind, String price) throws Exception {
        return ok(send("POST", "/api/charge-items", "ajay.admin", Map.of("code", code + run, "name", code + " " + run, "kind", kind, "price", price,
            "taxCategory", "EXEMPT", "sacCode", "999311"))).body().get("id").asString();
    }
    JsonNode bedIn(JsonNode ward, String code) {
        for (var b : ward.get("beds")) if (b.get("code").asString().equals(code)) return b;
        throw new AssertionError(code);
    }
    JsonNode wardOnBoard(JsonNode board, String id) {
        for (var w : board.get("wards")) if (w.get("id").asString().equals(id)) return w;
        throw new AssertionError("ward not on board");
    }
    /** What only admissions (DEV-051) and discharges will do: put a patient in a bed, or send it to cleaning. */
    void force(String bedId, String status, LocalDate expected) {
        tx.executeWithoutResult(t -> {
            TenantScope.apply(jdbc, TestData.TENANT_A);
            jdbc.sql("UPDATE bed SET status = ?, occupied_since = ?, expected_discharge_on = ?, version = version + 1 WHERE id = ?::uuid")
                .params(status, status.equals("OCCUPIED") ? java.sql.Timestamp.from(clock.instant()) : null, expected, bedId).update();
        });
    }

    @Test void classesWardsBedsAndTheBedBoard() throws Exception {
        var before = ok(send("GET", "/api/bed-board", "rita.reception", null)).body().get("counts");

        // a class's rate is a Room charge
        String room = charge("RM-GEN", "ROOM", "1500"), proc = charge("PR-X", "PROCEDURE", "100");
        assertThat(send("POST", "/api/bed-classes", "ajay.admin", Map.of("name", "General " + run, "chargeItemId", proc)).raw()).contains("bed-charge-not-room");
        assertThat(send("POST", "/api/bed-classes", "nina.nurse", Map.of("name", "General " + run, "chargeItemId", room)).status()).isEqualTo(403);
        var cls = ok(send("POST", "/api/bed-classes", "ajay.admin", Map.of("name", "General " + run, "chargeItemId", room))).body();
        assertThat(cls.get("dailyRate").asString()).isEqualTo("1500.00");
        String icuRoom = charge("RM-ICU", "ROOM", "6000");
        var icu = ok(send("POST", "/api/bed-classes", "ajay.admin", Map.of("name", "ICU " + run, "chargeItemId", icuRoom))).body();

        // a ward and its beds, sorted as people read codes
        assertThat(send("POST", "/api/wards", "nina.nurse", Map.of("name", "Ward " + run, "kind", "GENERAL")).status()).isEqualTo(403);
        var ward = ok(send("POST", "/api/wards", "ajay.admin", Map.of("name", "Ward " + run, "floor", "First", "kind", "GENERAL"))).body();
        String wid = ward.get("id").asString();
        assertThat(send("POST", "/api/wards", "ajay.admin", Map.of("name", "Ward " + run, "kind", "ICU")).raw()).contains("ward-exists");
        ward = ok(send("POST", "/api/wards/" + wid + "/beds", "ajay.admin", Map.of("bedClassId", cls.get("id").asString(), "codes", List.of("b10", "B2", "B1", "B3", "B4")))).body();
        assertThat(ward.get("beds").valueStream().map(b -> b.get("code").asString()).toList()).containsExactly("B1", "B2", "B3", "B4", "B10");
        assertThat(send("POST", "/api/wards/" + wid + "/beds", "ajay.admin", Map.of("bedClassId", cls.get("id").asString(), "codes", List.of("B2"))).raw()).contains("bed-exists");
        assertThat(send("POST", "/api/wards/" + wid + "/beds", "ajay.admin", Map.of("bedClassId", cls.get("id").asString(), "codes", List.of("B7", "b7"))).raw()).contains("bed-code-repeated");

        // B10 becomes an ICU bed
        var b10 = bedIn(ward, "B10");
        b10 = ok(send("PUT", "/api/beds/" + b10.get("id").asString(), "ajay.admin", Map.of("bedClassId", icu.get("id").asString(), "active", true, "version", b10.get("version").asInt()))).body();
        assertThat(b10.get("dailyRate").asString()).isEqualTo("6000.00");

        // patients in B1 (going home today) and B2 (tomorrow); B3 being cleaned
        force(bedIn(ward, "B1").get("id").asString(), "OCCUPIED", LocalDate.of(2027, 2, 15));
        force(bedIn(ward, "B2").get("id").asString(), "OCCUPIED", LocalDate.of(2027, 2, 16));
        force(bedIn(ward, "B3").get("id").asString(), "CLEANING", null);

        // a nurse blocks B4: a reason is needed; she cannot take a bed or send one to cleaning herself
        var board = ok(send("GET", "/api/bed-board", "nina.nurse", null)).body();
        var b4 = bedIn(wardOnBoard(board, wid), "B4");
        String b4id = b4.get("id").asString();
        assertThat(send("POST", "/api/beds/" + b4id + "/status", "nina.nurse", Map.of("status", "BLOCKED", "version", b4.get("version").asInt())).raw()).contains("bed-block-reason");
        assertThat(send("POST", "/api/beds/" + b4id + "/status", "nina.nurse", Map.of("status", "OCCUPIED", "version", b4.get("version").asInt())).raw()).contains("bed-move-not-allowed");
        assertThat(send("POST", "/api/beds/" + b4id + "/status", "rita.reception", Map.of("status", "BLOCKED", "reason", "Broken rail", "version", b4.get("version").asInt())).status()).isEqualTo(403);
        ok(send("POST", "/api/beds/" + b4id + "/status", "nina.nurse", Map.of("status", "BLOCKED", "reason", "Broken rail", "version", b4.get("version").asInt())));
        assertThat(send("POST", "/api/beds/" + b4id + "/status", "nina.nurse", Map.of("status", "FREE", "version", b4.get("version").asInt())).raw()).contains("bed-changed");

        // the board: every state, by bed and in the counts
        board = ok(send("GET", "/api/bed-board", "rita.reception", null)).body();
        var w = wardOnBoard(board, wid);
        assertThat(board.get("today").asString()).isEqualTo("2027-02-15");
        assertThat(bedIn(w, "B1").get("boardState").asString()).isEqualTo("DISCHARGE_DUE");
        assertThat(bedIn(w, "B2").get("boardState").asString()).isEqualTo("OCCUPIED");
        assertThat(bedIn(w, "B3").get("boardState").asString()).isEqualTo("CLEANING");
        assertThat(bedIn(w, "B4").get("boardState").asString()).isEqualTo("BLOCKED");
        assertThat(bedIn(w, "B4").get("blockedReason").asString()).isEqualTo("Broken rail");
        assertThat(bedIn(w, "B10").get("boardState").asString()).isEqualTo("FREE");
        var counts = board.get("counts");
        for (var e : Map.of("free", 1, "occupied", 1, "dischargeDue", 1, "cleaning", 1, "blocked", 1).entrySet())
            assertThat(counts.get(e.getKey()).asInt() - before.get(e.getKey()).asInt()).as(e.getKey()).isEqualTo(e.getValue());

        // the cleaned bed is ready again
        var b3 = bedIn(w, "B3");
        assertThat(ok(send("POST", "/api/beds/" + b3.get("id").asString() + "/status", "nina.nurse", Map.of("status", "FREE", "version", b3.get("version").asInt())))
            .body().get("boardState").asString()).isEqualTo("FREE");

        // the ward cannot be switched off with patients in it; a used class cannot be switched off; an occupied bed cannot be
        assertThat(send("PUT", "/api/wards/" + wid, "ajay.admin", Map.of("name", "Ward " + run, "kind", "GENERAL", "active", false, "version", w.get("version").asInt())).raw()).contains("ward-in-use");
        assertThat(send("PUT", "/api/bed-classes/" + icu.get("id").asString(), "ajay.admin", Map.of("name", "ICU " + run, "chargeItemId", icuRoom, "active", false, "version", icu.get("version").asInt())).raw()).contains("bed-class-in-use");
        var b1 = bedIn(w, "B1");
        assertThat(send("PUT", "/api/beds/" + b1.get("id").asString(), "ajay.admin", Map.of("bedClassId", cls.get("id").asString(), "active", false, "version", b1.get("version").asInt())).raw()).contains("bed-in-use");

        // who may read the board: staff who work with patients and admins; AmraCare operations staff may not
        assertThat(send("GET", "/api/bed-board", "dev.doctor", null).status()).isEqualTo(200);
        assertThat(send("GET", "/api/bed-board", "omkar.owner", null).status()).isEqualTo(200);
        assertThat(send("GET", "/api/bed-board", "pete.platform-ops", null).status()).isEqualTo(403);

        // another branch and another hospital see none of it
        var other = ok(send("GET", "/api/bed-board", "two-ajay.admin", null, TestData.FACILITY_A2.toString())).body();
        assertThat(other.get("wards").valueStream().noneMatch(x -> x.get("id").asString().equals(wid))).isTrue();
        assertThat(send("PUT", "/api/wards/" + wid, "two-ajay.admin", Map.of("name", "X " + run, "kind", "GENERAL", "version", 1), TestData.FACILITY_A2.toString()).raw()).contains("ward-not-found");
        var b = ok(send("GET", "/api/bed-board", "bob.admin~" + TestData.TENANT_B + "~" + TestData.FACILITY_B, null, TestData.FACILITY_B.toString())).body();
        assertThat(b.get("wards").valueStream().noneMatch(x -> x.get("id").asString().equals(wid))).isTrue();
        assertThat(ok(send("GET", "/api/bed-classes", "bob.admin~" + TestData.TENANT_B + "~" + TestData.FACILITY_B, null, TestData.FACILITY_B.toString())).body()
            .valueStream().noneMatch(x -> x.get("name").asString().endsWith(run))).isTrue();

        // every change is in the audit trail
        int audited = tx.execute(t -> { TenantScope.apply(jdbc, TestData.TENANT_A);
            return jdbc.sql("SELECT count(*) FROM audit_event WHERE action LIKE 'ipd.%' AND (entity_id = ?::uuid OR entity_id = ?::uuid)").params(wid, b4id).query(Integer.class).single(); });
        assertThat(audited).isGreaterThanOrEqualTo(3);
    }
}
