package in.amracare.pharmacy;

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
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/** DEV-055 done-when: below-par items create an indent automatically (handbook 9ao). */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class IndentsIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired TestClock.Settable clock;
    final HttpClient http = HttpClient.newBuilder().executor(Executors.newFixedThreadPool(20)).build();
    final JsonMapper json = JsonMapper.builder().build();
    static final String A = TestData.FACILITY_A.toString();
    final String run = UUID.randomUUID().toString().substring(0, 6).toUpperCase(Locale.ROOT);
    static JdbcClient app;

    @BeforeEach void setUp() {
        TestData.ensureSeeded();
        clock.setIst(LocalDateTime.of(2027, 3, 10, 11, 0));
        if (app == null) app = JdbcClient.create(new SingleConnectionDataSource(DatabaseIT.jdbcUrl(), "amracare_app", "amracare", true));
        app.sql("SELECT set_config('app.tenant_id', ?, false)").param(TestData.TENANT_A.toString()).query(String.class).single();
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
    Res ok(Res r) { assertThat(r.status()).as(r.raw()).isBetween(200, 204); return r; }
    static String id(JsonNode n) { return n.get("id").asString(); }

    String location(String kind) throws Exception {
        return id(ok(send("POST", "/api/stock-locations", "ajay.admin", Map.of("name", kind + " " + UUID.randomUUID().toString().substring(0, 8), "kind", kind))).body());
    }
    /** A consumable sold in pieces, with one batch; returns {item, batch}. */
    String[] item(String name) throws Exception {
        var it = ok(send("POST", "/api/stock-items", "pat.pharmacist", Map.of("name", name + " " + run, "kind", "CONSUMABLE", "baseUnit", "PIECE", "allowLoose", true,
            "gstRate", 12, "packs", List.of(Map.of("name", "Piece", "units", 1), Map.of("name", "Box", "units", 100))))).body();
        String box = null;
        for (var p : it.get("packs")) if (p.get("name").asString().equals("Box")) box = id(p);
        var b = ok(send("POST", "/api/stock-items/" + id(it) + "/batches", "pat.pharmacist", Map.of("batchNo", "B" + run, "expiry", "2028-12", "mrp", "500", "mrpPackId", box))).body();
        return new String[]{id(it), id(b.get("batches").get(0))};
    }
    void receive(String loc, String batch, long qty) throws Exception {
        ok(send("POST", "/api/stock/receive", "pat.pharmacist", Map.of("locationId", loc, "batchId", batch, "qty", qty, "unitCost", "2", "reason", "Opening stock")));
    }
    Res use(String loc, String item, long qty) throws Exception {
        return send("POST", "/api/stock/issue", "pat.pharmacist", Map.of("locationId", loc, "itemId", item, "qty", qty, "reason", "Used on the ward"));
    }
    long onHand(String loc, String item) {
        return app.sql("SELECT coalesce(sum(qty_units), 0) FROM stock_balance WHERE location_id = ?::uuid AND item_id = ?::uuid").params(loc, item).query(Long.class).single();
    }
    List<JsonNode> open(String ward) throws Exception {
        List<JsonNode> out = new ArrayList<>();
        for (var i : ok(send("GET", "/api/indents", "nina.nurse", null)).body()) if (i.get("locationId").asString().equals(ward)) out.add(i);
        return out;
    }
    static JsonNode line(JsonNode indent, String item) {
        for (var l : indent.get("lines")) if (l.get("itemId").asString().equals(item)) return l;
        return null;
    }

    @Test void belowParItemsGoOnTheWardStoresIndentByThemselves() throws Exception {
        String ward = location("WARD"), store = location("STORE");
        String[] gauze = item("Gauze swab"), syringe = item("Syringe 5 ml");
        receive(store, gauze[1], 200);
        receive(store, syringe[1], 50);
        receive(ward, gauze[1], 12);

        // keep 30, ask for more below 10: 12 is enough, so nothing yet
        var par = ok(send("PUT", "/api/par-levels", "pat.pharmacist", Map.of("locationId", ward, "itemId", gauze[0], "supplyLocationId", store, "minUnits", 10, "parUnits", 30))).body();
        assertThat(par.get("usable").asLong()).isEqualTo(12);
        assertThat(par.get("below").asBoolean()).isFalse();
        assertThat(open(ward)).isEmpty();

        // using 3 leaves 9: the indent is made in the same request, for 21 to get back to 30
        ok(use(ward, gauze[0], 3));
        var indents = open(ward);
        assertThat(indents).hasSize(1);
        var indent = indents.get(0);
        assertThat(indent.get("number").asString()).startsWith("IND/");
        assertThat(indent.get("auto").asBoolean()).isTrue();
        assertThat(indent.get("supplyLocationId").asString()).isEqualTo(store);
        assertThat(line(indent, gauze[0]).get("requestedUnits").asLong()).isEqualTo(21);
        assertThat(line(indent, gauze[0]).get("onHand").asLong()).isEqualTo(9);
        assertThat(line(indent, gauze[0]).get("availableAtSupply").asLong()).isEqualTo(200);

        // using 4 more: the same indent asks for 25 now
        ok(use(ward, gauze[0], 4));
        indents = open(ward);
        assertThat(indents).hasSize(1);
        assertThat(line(indents.get(0), gauze[0]).get("requestedUnits").asLong()).isEqualTo(25);

        // a nurse asks for syringes by hand: no par level, so she says which store; it joins the same indent
        assertThat(send("POST", "/api/indents/requests", "nina.nurse", Map.of("locationId", ward, "itemId", syringe[0], "units", 10)).raw()).contains("supply-needed");
        var asked = ok(send("POST", "/api/indents/requests", "nina.nurse", Map.of("locationId", ward, "supplyLocationId", store, "itemId", syringe[0], "units", 10, "note", "Dressing round"))).body();
        assertThat(id(asked)).isEqualTo(id(indent));
        assertThat(line(asked, syringe[0]).get("auto").asBoolean()).isFalse();
        assertThat(send("POST", "/api/indents/requests", "dev.doctor", Map.of("locationId", ward, "supplyLocationId", store, "itemId", syringe[0], "units", 1)).status()).isEqualTo(403);

        // the store issues it: the nurse may not; more than asked is refused; the stock moves and the indent closes
        String gl = id(line(asked, gauze[0])), sl = id(line(asked, syringe[0]));
        assertThat(send("POST", "/api/indents/" + id(indent) + "/issue", "nina.nurse", Map.of("lines", List.of(Map.of("lineId", gl, "units", 25)))).status()).isEqualTo(403);
        assertThat(send("POST", "/api/indents/" + id(indent) + "/issue", "pat.pharmacist", Map.of("lines", List.of(Map.of("lineId", gl, "units", 26)))).raw()).contains("issue-too-many");
        assertThat(send("POST", "/api/indents/" + id(indent) + "/issue", "pat.pharmacist", Map.of("lines", List.of(Map.of("lineId", gl, "units", 0)))).raw()).contains("indent-nothing");
        var issued = ok(send("POST", "/api/indents/" + id(indent) + "/issue", "pat.pharmacist", Map.of("lines", List.of(Map.of("lineId", gl, "units", 25), Map.of("lineId", sl, "units", 10))))).body();
        assertThat(issued.get("status").asString()).isEqualTo("ISSUED");
        assertThat(onHand(ward, gauze[0])).isEqualTo(30);
        assertThat(onHand(store, gauze[0])).isEqualTo(175);
        assertThat(onHand(ward, syringe[0])).isEqualTo(10);
        assertThat(send("POST", "/api/indents/" + id(indent) + "/issue", "pat.pharmacist", Map.of("lines", List.of(Map.of("lineId", gl, "units", 1)))).raw()).contains("indent-not-open");
        assertThat(open(ward)).isEmpty();
        assertThat(app.sql("SELECT count(*) FROM stock_movement WHERE ref_type = 'indent' AND ref_id = ?::uuid").param(id(indent)).query(Long.class).single()).isEqualTo(4);

        // given short: still below the minimum after the issue, so a new indent is there at once
        ok(use(ward, gauze[0], 25));                                     // 5 left: a new indent asks for 25
        var next = open(ward).get(0);
        assertThat(next.get("number").asString()).isNotEqualTo(indent.get("number").asString());
        ok(send("POST", "/api/indents/" + id(next) + "/issue", "pat.pharmacist", Map.of("lines", List.of(Map.of("lineId", id(line(next, gauze[0])), "units", 3)))));
        assertThat(onHand(ward, gauze[0])).isEqualTo(8);
        var again = open(ward);
        assertThat(again).hasSize(1);
        assertThat(line(again.get(0), gauze[0]).get("requestedUnits").asLong()).isEqualTo(22);

        // cancelled with a note
        assertThat(send("POST", "/api/indents/" + id(again.get(0)) + "/cancel", "pat.pharmacist", Map.of("note", "")).status()).isEqualTo(400);
        assertThat(ok(send("POST", "/api/indents/" + id(again.get(0)) + "/cancel", "pat.pharmacist", Map.of("note", "Sent by hand from the night store"))).body()
            .get("status").asString()).isEqualTo("CANCELLED");

        // a par level set when the store is already low puts the item on an indent at once
        ok(send("PUT", "/api/par-levels", "pat.pharmacist", Map.of("locationId", ward, "itemId", syringe[0], "supplyLocationId", store, "minUnits", 20, "parUnits", 40)));
        assertThat(line(open(ward).get(0), syringe[0]).get("requestedUnits").asLong()).isEqualTo(30);

        // par levels are for ward stores, above the minimum; nurses read but do not set them
        assertThat(send("PUT", "/api/par-levels", "pat.pharmacist", Map.of("locationId", store, "itemId", gauze[0], "supplyLocationId", ward, "minUnits", 1, "parUnits", 2)).raw()).contains("par-not-ward");
        assertThat(send("PUT", "/api/par-levels", "pat.pharmacist", Map.of("locationId", ward, "itemId", gauze[0], "supplyLocationId", store, "minUnits", 10, "parUnits", 10)).raw()).contains("par-below-min");
        assertThat(send("PUT", "/api/par-levels", "nina.nurse", Map.of("locationId", ward, "itemId", gauze[0], "supplyLocationId", store, "minUnits", 1, "parUnits", 2)).status()).isEqualTo(403);
        assertThat(ok(send("GET", "/api/par-levels?locationId=" + ward, "nina.nurse", null)).body()).hasSize(2);

        // the app cannot delete indents or par levels, nor change who asked
        assertThat(catchThrowable(() -> app.sql("DELETE FROM ward_indent_line WHERE indent_id = ?::uuid").param(id(indent)).update())).isNotNull();
        assertThat(catchThrowable(() -> app.sql("UPDATE ward_indent SET created_by = 'x' WHERE id = ?::uuid").param(id(indent)).update())).isNotNull();
        assertThat(catchThrowable(() -> app.sql("DELETE FROM substore_par WHERE location_id = ?::uuid").param(ward).update())).isNotNull();
    }

    @Test void twentyUsesAtOnceMakeOneIndentAskingForWhatIsMissing() throws Exception {
        String ward = location("WARD"), store = location("STORE");
        String[] gloves = item("Gloves pair");
        receive(store, gloves[1], 500);
        receive(ward, gloves[1], 40);
        ok(send("PUT", "/api/par-levels", "pat.pharmacist", Map.of("locationId", ward, "itemId", gloves[0], "supplyLocationId", store, "minUnits", 30, "parUnits", 50)));
        var pool = Executors.newFixedThreadPool(20);
        var start = new CountDownLatch(1);
        List<Future<Res>> tries = new ArrayList<>();
        for (int i = 0; i < 20; i++) tries.add(pool.submit(() -> { start.await(); return use(ward, gloves[0], 1); }));
        start.countDown();
        for (var f : tries) ok(f.get(60, TimeUnit.SECONDS));
        pool.shutdown();
        assertThat(onHand(ward, gloves[0])).isEqualTo(20);
        var indents = open(ward);
        assertThat(indents).hasSize(1);
        assertThat(indents.get(0).get("lines")).hasSize(1);
        assertThat(line(indents.get(0), gloves[0]).get("requestedUnits").asLong()).isEqualTo(30);
        assertThat(app.sql("SELECT count(*) FROM ward_indent WHERE location_id = ?::uuid").param(ward).query(Long.class).single()).isEqualTo(1);
    }
}
