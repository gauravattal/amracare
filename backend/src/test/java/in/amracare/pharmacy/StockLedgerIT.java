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

/** DEV-036 done-when: EC-23 and EC-30 hold under 50 parallel requests; the ledger and balances always agree. */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class StockLedgerIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired TestClock.Settable clock;
    final HttpClient http = HttpClient.newBuilder().executor(Executors.newFixedThreadPool(16)).build();
    final JsonMapper json = JsonMapper.builder().build();
    static final String A = TestData.FACILITY_A.toString();
    static JdbcClient app;
    String amox, strip;

    @BeforeEach void setUp() throws Exception {
        TestData.ensureSeeded();
        clock.setIst(LocalDateTime.of(2027, 3, 10, 11, 0));
        if (app == null) app = JdbcClient.create(new SingleConnectionDataSource(DatabaseIT.jdbcUrl(), "amracare_app", "amracare", true));
        app.sql("SELECT set_config('app.tenant_id', ?, false)").param(TestData.TENANT_A.toString()).query(String.class).single();
        ok(send("POST", "/api/drugs/starter", "ajay.admin", null));
        ok(send("POST", "/api/stock-items/from-medicines", "pat.pharmacist", null));
        var item = item("Amoxicillin 500 mg capsule");
        amox = item.get("id").asString();
        strip = pack(item, "Strip");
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
    Res ok(Res r) { assertThat(r.status()).as(r.raw()).isBetween(200, 201); return r; }
    JsonNode item(String name) throws Exception {
        for (var i : ok(send("GET", "/api/stock-items?limit=50&q=" + URLEncoder.encode(name, StandardCharsets.UTF_8), "nina.nurse", null)).body())
            if (i.get("name").asString().equals(name)) return i;
        throw new AssertionError(name);
    }
    static String pack(JsonNode item, String name) {
        for (var p : item.get("packs")) if (p.get("name").asString().equals(name)) return p.get("id").asString();
        throw new AssertionError(name);
    }
    String location() throws Exception {
        return ok(send("POST", "/api/stock-locations", "ajay.admin", Map.of("name", "Test " + UUID.randomUUID().toString().substring(0, 8), "kind", "WARD")))
            .body().get("id").asString();
    }
    String batch(String expiry) throws Exception {
        String no = "T" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        var b = ok(send("POST", "/api/stock-items/" + amox + "/batches", "pat.pharmacist", Map.of("batchNo", no, "expiry", expiry, "mrp", "70", "mrpPackId", strip))).body();
        for (var x : b.get("batches")) if (x.get("batchNo").asString().equals(no)) return x.get("id").asString();
        throw new AssertionError(no);
    }
    void receive(String loc, String batch, long qty) throws Exception {
        ok(send("POST", "/api/stock/receive", "pat.pharmacist", Map.of("locationId", loc, "batchId", batch, "qty", qty, "unitCost", "4.25", "reason", "Opening stock")));
    }
    long balance(String loc, String batch) {
        return app.sql("SELECT coalesce(sum(qty_units), 0) FROM stock_balance WHERE location_id = ?::uuid AND batch_id = ?::uuid").params(loc, batch).query(Long.class).single();
    }
    /** The ledger and the balance must agree, and no movement ever left a balance below zero. */
    void ledgerAgrees(String loc) {
        long ledger = app.sql("SELECT coalesce(sum(qty_units), 0) FROM stock_movement WHERE location_id = ?::uuid").param(loc).query(Long.class).single();
        long balances = app.sql("SELECT coalesce(sum(qty_units), 0) FROM stock_balance WHERE location_id = ?::uuid").param(loc).query(Long.class).single();
        assertThat(ledger).isEqualTo(balances);
        assertThat(app.sql("SELECT count(*) FROM stock_movement WHERE location_id = ?::uuid AND balance_after < 0").param(loc).query(Long.class).single()).isZero();
    }

    List<Res> parallel(int n, Callable<Res> call) throws Exception {
        var pool = Executors.newFixedThreadPool(n);
        var start = new CountDownLatch(1);
        try {
            List<Future<Res>> fs = new ArrayList<>();
            for (int i = 0; i < n; i++) fs.add(pool.submit(() -> { start.await(); return call.call(); }));
            start.countDown();
            List<Res> out = new ArrayList<>();
            for (var f : fs) out.add(f.get(60, TimeUnit.SECONDS));
            return out;
        } finally { pool.shutdownNow(); }
    }

    @Test void fiftyCountersOneBatchNeverOversell() throws Exception {
        // EC-23 + EC-30: 10 strips on the shelf, 50 counters each ask for one strip of the same batch at the same moment
        String loc = location(), b = batch("2028-06");
        receive(loc, b, 100);
        var results = parallel(50, () -> send("POST", "/api/stock/issue", "pat.pharmacist", Map.of("locationId", loc, "itemId", amox, "batchId", b, "qty", 10)));
        assertThat(results.stream().filter(r -> r.status() == 200).count()).isEqualTo(10);
        var refused = results.stream().filter(r -> r.status() != 200).toList();
        assertThat(refused).hasSize(40).allSatisfy(r -> {
            assertThat(r.status()).isEqualTo(422);
            assertThat(r.raw()).contains("stock-insufficient");
        });
        assertThat(balance(loc, b)).isZero();
        ledgerAgrees(loc);
    }

    @Test void fiftyCountersAcrossBatchesTakeSoonestExpiryFirst() throws Exception {
        // two batches; requests without a batch take from the soonest expiry first, never more than is there
        String loc = location(), soon = batch("2027-09"), later = batch("2028-09");
        receive(loc, later, 40);
        receive(loc, soon, 20);
        var results = parallel(50, () -> send("POST", "/api/stock/issue", "pat.pharmacist", Map.of("locationId", loc, "itemId", amox, "qty", 3)));
        assertThat(results.stream().filter(r -> r.status() == 200).count()).isEqualTo(20);  // 60 units ÷ 3
        assertThat(results.stream().filter(r -> r.status() == 422).count()).isEqualTo(30);
        assertThat(balance(loc, soon)).isZero();
        assertThat(balance(loc, later)).isZero();
        ledgerAgrees(loc);
    }

    @Test void fiftyEmergencyIssuesFlagTheRestAndTheNextReceiptSettlesThem() throws Exception {
        // EC-30: a ward asks 50 times for 2 capsules; 30 are in stock. 15 issue now, 35 become pending, none goes negative.
        String loc = location(), b = batch("2028-06");
        receive(loc, b, 30);
        var results = parallel(50, () -> send("POST", "/api/stock/emergency-issue", "nina.nurse",
            Map.of("locationId", loc, "itemId", amox, "qty", 2, "reason", "Ward 3 night")));
        assertThat(results).allSatisfy(r -> assertThat(r.status()).as(r.raw()).isEqualTo(200));
        long pendingUnits = results.stream().mapToLong(r -> r.body().get("pendingQty").asLong()).sum();
        assertThat(pendingUnits).isEqualTo(70);
        assertThat(balance(loc, b)).isZero();
        ledgerAgrees(loc);
        var open = ok(send("GET", "/api/stock/pending", "nina.nurse", null)).body();
        long openHere = 0;
        for (var p : open) if (p.get("locationId").asString().equals(loc)) openHere += p.get("qty").asLong();
        assertThat(openHere).isEqualTo(70);

        // the next receipt settles the oldest pending issues it can, in full
        receive(loc, b, 50);
        assertThat(balance(loc, b)).isZero();   // 25 pending issues of 2 = 50 units settled
        assertThat(app.sql("SELECT count(*) FROM stock_pending_issue WHERE location_id = ?::uuid AND settled_at IS NULL").param(loc).query(Long.class).single())
            .isEqualTo(10);
        assertThat(app.sql("SELECT count(*) FROM stock_movement WHERE location_id = ?::uuid AND kind = 'PENDING_SETTLED'").param(loc).query(Long.class).single())
            .isEqualTo(25);
        ledgerAgrees(loc);
    }

    @Test void adjustTransferExpiryAndPermissions() throws Exception {
        String store = location(), counter = location(), b = batch("2027-04"), fresh = batch("2028-04");
        receive(store, b, 50);
        receive(store, fresh, 20);

        // a count found 3 capsules fewer; never below zero
        ok(send("POST", "/api/stock/adjust", "pat.pharmacist", Map.of("locationId", store, "batchId", b, "delta", -3, "reason", "Count found 3 less")));
        assertThat(balance(store, b)).isEqualTo(47);
        assertThat(send("POST", "/api/stock/adjust", "pat.pharmacist", Map.of("locationId", store, "batchId", b, "delta", -48, "reason", "x")).raw())
            .contains("stock-insufficient");
        assertThat(send("POST", "/api/stock/adjust", "pat.pharmacist", Map.of("locationId", store, "batchId", b, "delta", 0, "reason", "x")).raw())
            .contains("no-change");

        // transfer store → counter
        var t = ok(send("POST", "/api/stock/transfer", "pat.pharmacist", Map.of("fromLocationId", store, "toLocationId", counter, "batchId", b, "qty", 20))).body();
        assertThat(t.get("movements")).hasSize(2);
        assertThat(balance(store, b)).isEqualTo(27);
        assertThat(balance(counter, b)).isEqualTo(20);
        assertThat(send("POST", "/api/stock/transfer", "pat.pharmacist", Map.of("fromLocationId", store, "toLocationId", counter, "batchId", b, "qty", 28)).raw())
            .contains("stock-insufficient");

        // without a batch the soonest expiry goes first
        var fefo = ok(send("POST", "/api/stock/issue", "pat.pharmacist", Map.of("locationId", store, "itemId", amox, "qty", 5))).body();
        assertThat(fefo.get("movements").get(0).get("batchId").asString()).isEqualTo(b);
        assertThat(balance(store, b)).isEqualTo(22);

        // balances and movements read back; costs come back in rupees
        var bal = ok(send("GET", "/api/stock/balances?itemId=" + amox + "&locationId=" + counter, "dev.doctor", null)).body();
        assertThat(bal).hasSize(1);
        assertThat(bal.get(0).get("qty").asLong()).isEqualTo(20);
        assertThat(bal.get(0).get("parts").get(0).get("pack").asString()).isEqualTo("Strip");
        var moves = ok(send("GET", "/api/stock/movements?itemId=" + amox, "pat.pharmacist", null)).body();
        assertThat(moves.findValuesAsString("unitCost")).contains("4.25");

        // after the batch's expiry month it is never issued or moved, and the other batch is offered instead
        clock.setIst(LocalDateTime.of(2027, 5, 2, 10, 0));
        assertThat(send("POST", "/api/stock/issue", "pat.pharmacist", Map.of("locationId", store, "itemId", amox, "batchId", b, "qty", 1)).raw())
            .contains("batch-expired");
        assertThat(send("POST", "/api/stock/transfer", "pat.pharmacist", Map.of("fromLocationId", store, "toLocationId", counter, "batchId", b, "qty", 1)).raw())
            .contains("batch-expired");
        var avail = ok(send("GET", "/api/stock/available?itemId=" + amox + "&locationId=" + store, "pat.pharmacist", null)).body();
        assertThat(avail.findValuesAsString("batchId")).containsExactly(fresh);
        var issued = ok(send("POST", "/api/stock/issue", "pat.pharmacist", Map.of("locationId", store, "itemId", amox, "qty", 5))).body();
        assertThat(issued.get("movements").get(0).get("batchId").asString()).isEqualTo(fresh);
        assertThat(send("POST", "/api/stock/issue", "pat.pharmacist", Map.of("locationId", store, "itemId", amox, "qty", 16)).raw())
            .contains("stock-insufficient");

        // permissions: a nurse reads and makes emergency issues but does not adjust or issue; a doctor only reads
        assertThat(send("POST", "/api/stock/issue", "nina.nurse", Map.of("locationId", store, "itemId", amox, "qty", 1)).status()).isEqualTo(403);
        assertThat(send("POST", "/api/stock/adjust", "dev.doctor", Map.of("locationId", store, "batchId", fresh, "delta", 1, "reason", "x")).status()).isEqualTo(403);
        assertThat(send("POST", "/api/stock/receive", "nina.nurse", Map.of("locationId", store, "batchId", fresh, "qty", 1, "reason", "x")).status()).isEqualTo(403);

        // an item that is not split below its pack cannot be issued in loose units
        var gloves = ok(send("POST", "/api/stock-items", "pat.pharmacist", Map.of("name", "Gloves " + UUID.randomUUID().toString().substring(0, 4),
            "kind", "CONSUMABLE", "baseUnit", "PAIR", "allowLoose", false, "gstRate", 12, "packs", List.of(Map.of("name", "Pack", "units", 5))))).body();
        assertThat(send("POST", "/api/stock/issue", "pat.pharmacist", Map.of("locationId", store, "itemId", gloves.get("id").asString(), "qty", 7)).raw())
            .contains("not-whole-packs");
        ledgerAgrees(store);
        ledgerAgrees(counter);

        // the ledger is insert-only for the app
        assertThat(org.assertj.core.api.Assertions.catchThrowable(() ->
            app.sql("UPDATE stock_movement SET qty_units = 1 WHERE location_id = ?::uuid").param(store).update())).isNotNull();
        assertThat(org.assertj.core.api.Assertions.catchThrowable(() ->
            app.sql("UPDATE stock_balance SET qty_units = -1 WHERE location_id = ?::uuid").param(store).update())).isNotNull();
    }
}
