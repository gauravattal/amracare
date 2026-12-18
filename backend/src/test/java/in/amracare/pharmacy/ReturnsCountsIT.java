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
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;

/** DEV-038 done-when: EC-28 (returns) and EC-29 (stock counts) pass. */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class ReturnsCountsIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired TestClock.Settable clock;
    final HttpClient http = HttpClient.newBuilder().executor(Executors.newFixedThreadPool(8)).build();
    final JsonMapper json = JsonMapper.builder().build();
    static final String A = TestData.FACILITY_A.toString();
    static JdbcClient app;
    final String run = UUID.randomUUID().toString().substring(0, 6).toUpperCase(Locale.ROOT);

    @BeforeEach void setUp() {
        TestData.ensureSeeded();
        clock.setIst(LocalDateTime.of(2027, 3, 10, 11, 0));
        if (app == null) app = JdbcClient.create(new SingleConnectionDataSource(DatabaseIT.jdbcUrl(), "amracare_app", "amracare", true));
        app.sql("SELECT set_config('app.tenant_id', ?, false)").param(TestData.TENANT_A.toString()).query(String.class).single();
    }
    @AfterEach void tearDown() throws Exception {
        clock.reset();
        send("PUT", "/api/pharmacy-setting", "ajay.admin", Map.of("returnWindowDays", 7));
    }

    record Res(int status, JsonNode body, String raw) {}
    HttpResponse<String> raw(String method, String path, String token, Object body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Authorization", "Bearer " + token).header("Content-Type", "application/json").header("X-Facility-Id", A);
        if (!method.equals("GET")) b.header("Idempotency-Key", "k-" + UUID.randomUUID());
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }
    Res send(String method, String path, String token, Object body) throws Exception {
        var r = raw(method, path, token, body);
        boolean isJson = r.headers().firstValue("Content-Type").orElse("").contains("json");
        return new Res(r.statusCode(), isJson && !r.body().isBlank() ? json.readTree(r.body()) : null, r.body());
    }
    Res ok(Res r) { assertThat(r.status()).as(r.raw()).isBetween(200, 204); return r; }

    JsonNode item(String name) throws Exception {
        return ok(send("POST", "/api/stock-items", "pat.pharmacist", Map.of("name", name + " " + run, "kind", "CONSUMABLE", "baseUnit", "CAPSULE",
            "allowLoose", true, "gstRate", 12, "packs", List.of(Map.of("name", "Strip", "units", 10))))).body();
    }
    String batch(JsonNode item, String no, String mrp) throws Exception {
        var b = ok(send("POST", "/api/stock-items/" + item.get("id").asString() + "/batches", "pat.pharmacist",
            Map.of("batchNo", no + run, "expiry", "2030-06", "mrp", mrp, "mrpPackId", item.get("packs").get(0).get("id").asString()))).body();
        for (var x : b.get("batches")) if (x.get("batchNo").asString().equals(no + run)) return x.get("id").asString();
        throw new AssertionError(no);
    }
    String location(String name) throws Exception {
        return ok(send("POST", "/api/stock-locations", "ajay.admin", Map.of("name", name + " " + run, "kind", "STORE"))).body().get("id").asString();
    }
    void receive(String loc, String batch, long qty) throws Exception {
        ok(send("POST", "/api/stock/receive", "pat.pharmacist", Map.of("locationId", loc, "batchId", batch, "qty", qty, "reason", "Opening stock")));
    }
    long balance(String loc, String batch) {
        return app.sql("SELECT coalesce(sum(qty_units), 0) FROM stock_balance WHERE location_id = ?::uuid AND batch_id = ?::uuid").params(loc, batch).query(Long.class).single();
    }
    long balance(String loc) {
        return app.sql("SELECT coalesce(sum(qty_units), 0) FROM stock_balance WHERE location_id = ?::uuid").param(loc).query(Long.class).single();
    }
    Res giveBack(String disp, String line, long qty) throws Exception {
        return send("POST", "/api/dispense-returns", "pat.pharmacist", Map.of("dispensationId", disp, "reason", "Course changed",
            "lines", List.of(Map.of("dispensationLineId", line, "qty", qty))));
    }

    @Test void sealedPacksComeBackWithinTheWindowIntoTheirBatchWithACreditNote() throws Exception {
        var it = item("Return caps");
        String id = it.get("id").asString(), loc = location("Counter"), b = batch(it, "RB", "70");
        receive(loc, b, 100);
        var d = ok(send("POST", "/api/dispensations", "pat.pharmacist", Map.of("locationId", loc, "lines", List.of(Map.of("itemId", id, "batchId", b, "qty", 25))))).body();
        assertThat(d.get("total").asString()).isEqualTo("175.00");   // 2 strips at ₹70 + 5 at ₹7
        String disp = d.get("id").asString();
        var r = ok(send("GET", "/api/dispense-returns/returnable?ref=" + URLEncoder.encode(d.get("number").asString(), StandardCharsets.UTF_8), "pat.pharmacist", null)).body();
        assertThat(r.get("dispensationId").asString()).isEqualTo(disp);
        assertThat(r.get("withinWindow").asBoolean()).isTrue();
        assertThat(r.get("lastReturnDay").asString()).isEqualTo("2027-03-17");
        var line = r.get("lines").get(0);
        assertThat(line.get("sealedPackUnits").asInt()).isEqualTo(10);
        assertThat(line.get("sealedPackName").asString()).isEqualTo("Strip");
        String lineId = line.get("dispensationLineId").asString();

        assertThat(giveBack(disp, lineId, 5).raw()).contains("not-sealed");
        assertThat(giveBack(disp, lineId, 30).raw()).contains("return-too-many");
        var cn = ok(giveBack(disp, lineId, 20)).body();
        assertThat(cn.get("number").asString()).startsWith("CN/");
        assertThat(cn.get("credit").asString()).isEqualTo("140.00");   // ₹175 × 20 ÷ 25, never more than was charged
        assertThat(balance(loc, b)).isEqualTo(95);                    // back into the same batch
        assertThat(app.sql("SELECT count(*) FROM stock_movement WHERE batch_id = ?::uuid AND kind = 'RETURN' AND qty_units = 20").param(b).query(Long.class).single()).isEqualTo(1);
        assertThat(giveBack(disp, lineId, 10).raw()).contains("return-too-many");   // only 5 loose left
        var again = ok(send("GET", "/api/dispense-returns/returnable?ref=" + disp, "pat.pharmacist", null)).body();
        assertThat(again.get("lines").get(0).get("returned").asLong()).isEqualTo(20);

        var page = raw("GET", "/api/dispense-returns/" + cn.get("id").asString() + "/credit-note", "pat.pharmacist", null);
        assertThat(page.headers().firstValue("Content-Type").orElse("")).startsWith("text/html");
        assertThat(page.body()).contains("Credit note " + cn.get("number").asString()).contains("Total credit ₹140.00").contains("Course changed");
        assertThat(ok(send("GET", "/api/dispense-returns?dispensationId=" + disp, "pat.pharmacist", null)).body()).hasSize(1);

        // the window is the hospital's setting; after it, returns are refused
        assertThat(send("PUT", "/api/pharmacy-setting", "pat.pharmacist", Map.of("returnWindowDays", 2)).status()).isEqualTo(403);
        ok(send("PUT", "/api/pharmacy-setting", "ajay.admin", Map.of("returnWindowDays", 2)));
        assertThat(ok(send("GET", "/api/pharmacy-setting", "pat.pharmacist", null)).body().get("returnWindowDays").asInt()).isEqualTo(2);
        var d2 = ok(send("POST", "/api/dispensations", "pat.pharmacist", Map.of("locationId", loc, "lines", List.of(Map.of("itemId", id, "batchId", b, "qty", 10))))).body();
        clock.setIst(LocalDateTime.of(2027, 3, 13, 9, 0));
        var r2 = ok(send("GET", "/api/dispense-returns/returnable?ref=" + d2.get("id").asString(), "pat.pharmacist", null)).body();
        assertThat(r2.get("withinWindow").asBoolean()).isFalse();
        assertThat(giveBack(d2.get("id").asString(), r2.get("lines").get(0).get("dispensationLineId").asString(), 10).raw()).contains("return-window-passed");
        assertThat(send("POST", "/api/dispense-returns", "nina.nurse", Map.of("dispensationId", disp, "reason", "x",
            "lines", List.of(Map.of("dispensationLineId", lineId, "qty", 10)))).status()).isEqualTo(403);
    }

    @Test void aCountFreezesTheLocationAndItsDifferenceIsApprovedBySomeoneElse() throws Exception {
        var it = item("Count caps");
        String id = it.get("id").asString(), loc = location("Store"), other = location("Other");
        String a = batch(it, "CA", "70"), b = batch(it, "CB", "70"), c = batch(it, "CC", "70");
        receive(loc, a, 50); receive(loc, b, 30); receive(other, a, 10);

        var count = ok(send("POST", "/api/stock-counts", "pat.pharmacist", Map.of("locationId", loc))).body();
        String cid = count.get("id").asString();
        assertThat(count.get("status").asString()).isEqualTo("OPEN");
        assertThat(count.get("lines")).hasSize(2);
        assertThat(count.get("lines").get(0).get("expected").isNull()).as("a blind count").isTrue();
        assertThat(send("POST", "/api/stock-counts", "pat.pharmacist", Map.of("locationId", loc)).raw()).contains("count-open");

        // frozen: nothing moves in or out of the location; other locations carry on
        assertThat(send("POST", "/api/stock/issue", "pat.pharmacist", Map.of("locationId", loc, "itemId", id, "qty", 1)).raw()).contains("location-counting");
        assertThat(send("POST", "/api/stock/receive", "pat.pharmacist", Map.of("locationId", loc, "batchId", c, "qty", 5, "reason", "x")).raw()).contains("location-counting");
        assertThat(send("POST", "/api/stock/transfer", "pat.pharmacist", Map.of("fromLocationId", other, "toLocationId", loc, "batchId", a, "qty", 1)).raw()).contains("location-counting");
        ok(send("POST", "/api/stock/issue", "pat.pharmacist", Map.of("locationId", other, "itemId", id, "qty", 1)));

        // counted: A 48, B not yet; C found on the shelf
        Map<String, String> lines = new HashMap<>();
        for (var l : count.get("lines")) lines.put(l.get("batchId").asString(), l.get("id").asString());
        ok(send("PUT", "/api/stock-counts/" + cid + "/entries", "pat.pharmacist", Map.of("entries", List.of(Map.of("lineId", lines.get(a), "counted", 48),
            Map.of("batchId", c, "counted", 10)))));
        assertThat(send("POST", "/api/stock-counts/" + cid + "/submit", "pat.pharmacist", Map.of("version", 1)).raw()).contains("count-incomplete");
        ok(send("PUT", "/api/stock-counts/" + cid + "/entries", "pat.pharmacist", Map.of("entries", List.of(Map.of("lineId", lines.get(b), "counted", 30)))));
        assertThat(send("POST", "/api/stock-counts/" + cid + "/submit", "pat.pharmacist", Map.of("version", 9)).raw()).contains("count-changed");
        var sub = ok(send("POST", "/api/stock-counts/" + cid + "/submit", "pat.pharmacist", Map.of("version", 1))).body();
        assertThat(sub.get("status").asString()).isEqualTo("SUBMITTED");
        Map<String, Long> diff = new HashMap<>();
        for (var l : sub.get("lines")) diff.put(l.get("batchId").asString(), l.get("difference").asLong());
        assertThat(diff).containsEntry(a, -2L).containsEntry(b, 0L).containsEntry(c, 10L);
        assertThat(send("POST", "/api/stock/issue", "pat.pharmacist", Map.of("locationId", loc, "itemId", id, "qty", 1)).raw()).contains("location-counting");

        // the pharmacist cannot approve; the admin does; the stock is adjusted and the location is free
        assertThat(send("POST", "/api/stock-counts/" + cid + "/decide", "pat.pharmacist", Map.of("approve", true, "version", 2)).status()).isEqualTo(403);
        var done = ok(send("POST", "/api/stock-counts/" + cid + "/decide", "ajay.admin", Map.of("approve", true, "note", "Checked the shelf", "version", 2))).body();
        assertThat(done.get("status").asString()).isEqualTo("APPROVED");
        assertThat(balance(loc, a)).isEqualTo(48);
        assertThat(balance(loc, b)).isEqualTo(30);
        assertThat(balance(loc, c)).isEqualTo(10);
        assertThat(app.sql("SELECT count(*) FROM stock_movement WHERE ref_id = ?::uuid AND kind = 'ADJUSTMENT' AND ref_type = 'count'").param(cid).query(Long.class).single()).isEqualTo(2);
        ok(send("POST", "/api/stock/issue", "pat.pharmacist", Map.of("locationId", loc, "itemId", id, "qty", 1)));
        assertThat(send("POST", "/api/stock-counts/" + cid + "/decide", "omkar.owner", Map.of("approve", false, "version", 3)).raw()).contains("count-not-submitted");

        // a rejected count changes nothing; a cancelled one frees the location
        var c2 = ok(send("POST", "/api/stock-counts", "pat.pharmacist", Map.of("locationId", loc))).body();
        String c2id = c2.get("id").asString();
        List<Map<String, Object>> zeros = new ArrayList<>();
        for (var l : c2.get("lines")) zeros.add(Map.of("lineId", l.get("id").asString(), "counted", 0));
        ok(send("PUT", "/api/stock-counts/" + c2id + "/entries", "pat.pharmacist", Map.of("entries", zeros)));
        ok(send("POST", "/api/stock-counts/" + c2id + "/submit", "pat.pharmacist", Map.of("version", 1)));
        assertThat(ok(send("POST", "/api/stock-counts/" + c2id + "/decide", "omkar.owner", Map.of("approve", false, "note", "Count again", "version", 2))).body()
            .get("status").asString()).isEqualTo("REJECTED");
        assertThat(balance(loc)).isEqualTo(87);
        var c3 = ok(send("POST", "/api/stock-counts", "pat.pharmacist", Map.of("locationId", loc))).body();
        ok(send("POST", "/api/stock-counts/" + c3.get("id").asString() + "/cancel", "pat.pharmacist", Map.of("version", 1)));
        ok(send("POST", "/api/stock/issue", "pat.pharmacist", Map.of("locationId", loc, "itemId", id, "qty", 1)));
        assertThat(send("GET", "/api/stock-counts", "nina.nurse", null).status()).isEqualTo(403);
    }

    @Test void aCountStartedDuringBusyIssuesMissesNothing() throws Exception {
        var it = item("Busy caps");
        String id = it.get("id").asString(), loc = location("Busy"), b = batch(it, "BB", "70");
        receive(loc, b, 200);
        var pool = Executors.newFixedThreadPool(21);
        var go = new CountDownLatch(1);
        List<Future<Res>> issues = new ArrayList<>();
        for (int i = 0; i < 20; i++) issues.add(pool.submit(() -> { go.await(); return send("POST", "/api/stock/issue", "pat.pharmacist", Map.of("locationId", loc, "itemId", id, "qty", 3)); }));
        Future<Res> start = pool.submit(() -> { go.await(); Thread.sleep(5); return send("POST", "/api/stock-counts", "pat.pharmacist", Map.of("locationId", loc)); });
        go.countDown();
        for (var f : issues) {
            Res r = f.get(60, TimeUnit.SECONDS);
            assertThat(r.status() == 200 || r.raw().contains("location-counting")).as(r.raw()).isTrue();
        }
        var count = ok(start.get(60, TimeUnit.SECONDS)).body();
        pool.shutdown();
        long expected = app.sql("SELECT sum(expected_units) FROM stock_count_line WHERE count_id = ?::uuid").param(count.get("id").asString()).query(Long.class).single();
        assertThat(expected).as("the snapshot equals the balance: no movement slipped past the start").isEqualTo(balance(loc));
    }
}
