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
import java.time.*;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/** DEV-035 done-when: EC-26 (free goods at zero cost, average cost), EC-27 (MRP per batch), EC-31 (our own labels). */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class PurchasesIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired TestClock.Settable clock;
    final HttpClient http = HttpClient.newHttpClient();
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
    @AfterEach void tearDown() { clock.reset(); }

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
    Res ok(Res r) { assertThat(r.status()).as(r.raw()).isBetween(200, 201); return r; }
    static String pack(JsonNode item, String name) {
        for (var p : item.get("packs")) if (p.get("name").asString().equals(name)) return p.get("id").asString();
        throw new AssertionError(name);
    }
    long balance(String loc, String item) {
        return app.sql("SELECT coalesce(sum(qty_units), 0) FROM stock_balance WHERE location_id = ?::uuid AND item_id = ?::uuid").params(loc, item).query(Long.class).single();
    }
    static Map<String, Object> line(String item, String pack, int qty, int free, String rate, String disc, String gst, String batch, String expiry, String mrp, String mrpPack) {
        var m = new HashMap<String, Object>(Map.of("itemId", item, "packId", pack, "qtyPacks", qty, "freePacks", free, "rate", rate, "gstRate", gst,
            "batchNo", batch, "expiry", expiry, "mrp", mrp, "mrpPackId", mrpPack));
        if (disc != null) m.put("discountPct", disc);
        return m;
    }
    Map<String, Object> grn(String supplier, String order, String loc, String invoice, String total, List<Map<String, Object>> lines) {
        var m = new HashMap<String, Object>(Map.of("supplierId", supplier, "locationId", loc, "invoiceNo", invoice, "invoiceDate", "2027-03-08", "lines", lines));
        if (order != null) m.put("orderId", order);
        if (total != null) m.put("invoiceTotal", total);
        return m;
    }

    @Test void receiveGoodsFreePacksAverageCostMrpAndLabels() throws Exception {
        // a fresh item (its average cost starts here), a supplier and a location
        var item = ok(send("POST", "/api/stock-items", "pat.pharmacist", Map.of("name", "Test tablets & co " + run, "kind", "CONSUMABLE", "baseUnit", "TABLET",
            "allowLoose", true, "gstRate", 12, "packs", List.of(Map.of("name", "Strip", "units", 10), Map.of("name", "Box", "units", 100))))).body();
        String it = item.get("id").asString(), strip = pack(item, "Strip"), box = pack(item, "Box");
        var sup = ok(send("POST", "/api/suppliers", "pat.pharmacist", Map.of("name", "Amravati Pharma " + run, "gstin", "27AAPFU0939F1ZV", "phone", "9822000000"))).body();
        String s = sup.get("id").asString();
        assertThat(send("POST", "/api/suppliers", "pat.pharmacist", Map.of("name", "amravati pharma " + run)).raw()).contains("supplier-exists");
        assertThat(send("POST", "/api/suppliers", "pat.pharmacist", Map.of("name", "X " + run, "gstin", "27AAPFU0939F1Z")).status()).isEqualTo(400);
        String loc = ok(send("POST", "/api/stock-locations", "ajay.admin", Map.of("name", "Store " + run, "kind", "STORE"))).body().get("id").asString();

        // a purchase order for 5 boxes
        var po = ok(send("POST", "/api/purchase-orders", "pat.pharmacist", Map.of("supplierId", s, "lines",
            List.of(Map.of("itemId", it, "packId", box, "qtyPacks", 5, "rate", "500"))))).body();
        assertThat(po.get("number").asString()).startsWith("PO/");
        assertThat(po.get("status").asString()).isEqualTo("ORDERED");
        String poId = po.get("id").asString(), poLine = po.get("lines").get(0).get("id").asString();
        assertThat(po.get("lines").get(0).get("orderedUnits").asLong()).isEqualTo(500);

        // GRN 1 against the order: 3 boxes paid + 1 box free, ₹500 a box, 10% off, 12% GST → ₹1,512.00
        String b1 = "G1" + run;
        var l1 = line(it, box, 3, 1, "500", "10", "12", b1.toLowerCase(Locale.ROOT), "2028-06", "70", strip);
        l1.put("orderLineId", poLine);
        var g1 = ok(send("POST", "/api/grns", "pat.pharmacist", grn(s, poId, loc, "INV-" + run, "1512", List.of(l1)))).body();
        assertThat(g1.get("number").asString()).startsWith("GRN/");
        assertThat(g1.get("total").asString()).isEqualTo("1512.00");
        var gl = g1.get("lines").get(0);
        assertThat(gl.get("batchNo").asString()).isEqualTo(b1);
        assertThat(gl.get("units").asLong()).isEqualTo(300);
        assertThat(gl.get("freeUnits").asLong()).isEqualTo(100);
        assertThat(gl.get("amount").asString()).isEqualTo("1512.00");
        assertThat(gl.get("unitCost").asString()).isEqualTo("3.78");       // 1512 ÷ 400 tablets, free ones included
        assertThat(g1.get("labelCount").asInt()).isEqualTo(4);
        assertThat(balance(loc, it)).isEqualTo(400);
        // EC-26: free goods come in at zero cost
        var costs = app.sql("SELECT qty_units || '@' || unit_cost_paise FROM stock_movement WHERE ref_id = ?::uuid ORDER BY qty_units DESC")
            .param(g1.get("id").asString()).query(String.class).list();
        assertThat(costs).containsExactly("300@504.0000", "100@0.0000");
        assertThat(ok(send("GET", "/api/stock-items/" + it + "/cost", "nina.nurse", null)).body().get("averageUnitCost").asString()).isEqualTo("3.78");
        assertThat(ok(send("GET", "/api/purchase-orders/" + poId, "pat.pharmacist", null)).body().get("status").asString()).isEqualTo("PART_RECEIVED");

        // GRN 2 without an order, another batch with another MRP: the average moves (EC-26), each batch keeps its MRP (EC-27)
        String b2 = "G2" + run;
        var g2 = ok(send("POST", "/api/grns", "pat.pharmacist", grn(s, null, loc, "INV2-" + run, "1200.50",
            List.of(line(it, box, 2, 0, "600", null, "0", b2, "2028-09", "80", strip))))).body();
        assertThat(g2.get("total").asString()).isEqualTo("1200.00");
        assertThat(ok(send("GET", "/api/stock-items/" + it + "/cost", "pat.pharmacist", null)).body().get("averageUnitCost").asString()).isEqualTo("4.52");
        var full = ok(send("GET", "/api/stock-items/" + it, "pat.pharmacist", null)).body();
        Map<String, String> mrps = new HashMap<>();
        for (var b : full.get("batches")) mrps.put(b.get("batchNo").asString(), b.get("mrp").asString());
        assertThat(mrps).containsEntry(b1, "70.00").containsEntry(b2, "80.00");

        // the rest of the order, same batch and MRP: the batch is reused, the order is received, the average moves again
        var l3 = line(it, box, 1, 0, "500", "10", "12", b1, "2028-06", "70", strip);
        l3.put("orderLineId", poLine);
        ok(send("POST", "/api/grns", "pat.pharmacist", grn(s, poId, loc, "INV3-" + run, null, List.of(l3))));
        assertThat(ok(send("GET", "/api/purchase-orders/" + poId, "pat.pharmacist", null)).body().get("status").asString()).isEqualTo("RECEIVED");
        assertThat(ok(send("GET", "/api/stock-items/" + it + "/cost", "pat.pharmacist", null)).body().get("averageUnitCost").asString()).isEqualTo("4.594286");
        assertThat(app.sql("SELECT count(*) FROM stock_batch WHERE item_id = ?::uuid").param(it).query(Long.class).single()).isEqualTo(2);
        assertThat(balance(loc, it)).isEqualTo(700);

        // refusals
        assertThat(send("POST", "/api/grns", "pat.pharmacist", grn(s, null, loc, "INV4-" + run, null,
            List.of(line(it, box, 1, 0, "500", null, "0", b1, "2028-06", "75", strip)))).raw()).contains("batch-mrp-differs");
        assertThat(send("POST", "/api/grns", "pat.pharmacist", grn(s, null, loc, "INV4-" + run, null,
            List.of(line(it, box, 1, 0, "500", null, "0", b1, "2028-07", "70", strip)))).raw()).contains("batch-expiry-differs");
        assertThat(send("POST", "/api/grns", "pat.pharmacist", grn(s, null, loc, "INV4-" + run, null,
            List.of(line(it, box, 1, 0, "800", null, "12", "G5" + run, "2028-06", "70", strip)))).raw()).contains("rate-above-mrp");   // ₹8.96 > ₹7.00 a tablet
        assertThat(send("POST", "/api/grns", "pat.pharmacist", grn(s, null, loc, "inv-" + run, null,
            List.of(line(it, box, 1, 0, "500", null, "0", "G6" + run, "2028-06", "70", strip)))).raw()).contains("invoice-received");
        assertThat(send("POST", "/api/grns", "pat.pharmacist", grn(s, null, loc, "INV5-" + run, "999",
            List.of(line(it, box, 1, 0, "500", null, "0", "G7" + run, "2028-06", "70", strip)))).raw()).contains("total-mismatch");
        assertThat(send("POST", "/api/grns", "pat.pharmacist", grn(s, poId, loc, "INV6-" + run, null,
            List.of(line(it, box, 1, 0, "500", null, "0", "G8" + run, "2028-06", "70", strip)))).raw()).contains("order-not-open");
        assertThat(send("POST", "/api/grns", "pat.pharmacist", grn(s, null, loc, "INV7-" + run, null,
            List.of(line(it, box, 1, 0, "500", null, "0", "G9" + run, "2027-02", "70", strip)))).raw()).contains("batch-expired");
        var future = grn(s, null, loc, "INV8-" + run, null, List.of(line(it, box, 1, 0, "500", null, "0", "GA" + run, "2028-06", "70", strip)));
        future.put("invoiceDate", "2027-03-11");
        assertThat(send("POST", "/api/grns", "pat.pharmacist", future).raw()).contains("invoice-date-future");
        assertThat(send("POST", "/api/grns", "nina.nurse", grn(s, null, loc, "INV9-" + run, null,
            List.of(line(it, box, 1, 0, "500", null, "0", "GB" + run, "2028-06", "70", strip)))).status()).isEqualTo(403);
        assertThat(balance(loc, it)).isEqualTo(700);   // nothing refused came in

        // a cancelled order cannot be received; a received one cannot be cancelled
        var po2 = ok(send("POST", "/api/purchase-orders", "pat.pharmacist", Map.of("supplierId", s, "lines", List.of(Map.of("itemId", it, "packId", strip, "qtyPacks", 3))))).body();
        assertThat(send("POST", "/api/purchase-orders/" + poId + "/cancel", "pat.pharmacist", Map.of("reason", "x", "version", 1)).raw()).contains("order-not-open");
        assertThat(ok(send("POST", "/api/purchase-orders/" + po2.get("id").asString() + "/cancel", "pat.pharmacist",
            Map.of("reason", "Ordered twice", "version", po2.get("version").asInt()))).body().get("status").asString()).isEqualTo("CANCELLED");

        // EC-31: our own labels, one per pack received, escaped
        var labels = raw("GET", "/api/grns/" + g1.get("id").asString() + "/labels", "pat.pharmacist", null);
        assertThat(labels.statusCode()).isEqualTo(200);
        assertThat(labels.headers().firstValue("Content-Type").orElse("")).startsWith("text/html");
        assertThat(labels.body().split("class=\"label\"", -1)).hasSize(5);
        assertThat(labels.body()).contains("Test tablets &amp; co " + run).contains("Batch " + b1 + " · Exp 06/2028").contains("MRP ₹70.00 per Strip")
            .doesNotContain("& co");
        assertThat(ok(send("GET", "/api/grns", "nina.nurse", null)).body().findValuesAsString("number")).contains(g1.get("number").asString());

        // the receipt is insert-only
        assertThat(catchThrowable(() -> app.sql("UPDATE grn_line SET amount_paise = 1 WHERE item_id = ?::uuid").param(it).update())).isNotNull();
        assertThat(catchThrowable(() -> app.sql("UPDATE grn SET total_paise = 1 WHERE supplier_id = ?::uuid").param(s).update())).isNotNull();
    }
}
