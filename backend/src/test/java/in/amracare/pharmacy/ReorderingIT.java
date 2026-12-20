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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.*;
import java.time.*;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/** DEV-039 done-when: alerts at the set levels; the reorder list is grouped by supplier, ready to share. */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class ReorderingIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired TestClock.Settable clock;
    final HttpClient http = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    static final String A = TestData.FACILITY_A.toString();
    final String run = UUID.randomUUID().toString().substring(0, 6).toUpperCase(Locale.ROOT);

    @BeforeEach void setUp() { TestData.ensureSeeded(); clock.setIst(LocalDateTime.of(2027, 1, 10, 11, 0)); }
    @AfterEach void tearDown() throws Exception {
        clock.reset();
        send("PUT", "/api/pharmacy-setting", "ajay.admin", Map.of("returnWindowDays", 7, "expiryAlertDays", 90));
    }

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
    static String pack(JsonNode item, String name) {
        for (var p : item.get("packs")) if (p.get("name").asString().equals(name)) return p.get("id").asString();
        throw new AssertionError(name);
    }
    String batch(JsonNode item, String no, String expiry) throws Exception {
        var b = ok(send("POST", "/api/stock-items/" + item.get("id").asString() + "/batches", "pat.pharmacist",
            Map.of("batchNo", no + run, "expiry", expiry, "mrp", "70", "mrpPackId", pack(item, "Strip")))).body();
        for (var x : b.get("batches")) if (x.get("batchNo").asString().equals(no + run)) return x.get("id").asString();
        throw new AssertionError(no);
    }
    void receive(String loc, String batch, long qty) throws Exception {
        ok(send("POST", "/api/stock/receive", "pat.pharmacist", Map.of("locationId", loc, "batchId", batch, "qty", qty, "reason", "Opening stock")));
    }

    @Test void lowStockExpiryAlertsAndAReorderListBySupplier() throws Exception {
        var item = ok(send("POST", "/api/stock-items", "pat.pharmacist", Map.of("name", "Reorder caps " + run, "kind", "CONSUMABLE", "baseUnit", "CAPSULE",
            "allowLoose", true, "gstRate", 12, "packs", List.of(Map.of("name", "Strip", "units", 10), Map.of("name", "Box", "units", 100))))).body();
        String id = item.get("id").asString(), box = pack(item, "Box");
        String loc = ok(send("POST", "/api/stock-locations", "ajay.admin", Map.of("name", "Store " + run, "kind", "STORE"))).body().get("id").asString();
        String old = batch(item, "OLD", "2027-02");
        receive(loc, old, 10);
        clock.setIst(LocalDateTime.of(2027, 3, 10, 11, 0));   // the old batch has now expired
        String soon = batch(item, "SOON", "2027-03"), later = batch(item, "LATE", "2030-01");
        receive(loc, soon, 30); receive(loc, later, 20);

        // the supplier of the last goods receipt: 1 box at ₹500
        String sup = ok(send("POST", "/api/suppliers", "pat.pharmacist", Map.of("name", "Reorder Pharma " + run, "phone", "9822012345"))).body().get("id").asString();
        ok(send("POST", "/api/grns", "pat.pharmacist", Map.of("supplierId", sup, "locationId", loc, "invoiceNo", "R-" + run, "invoiceDate", "2027-03-09",
            "lines", List.of(Map.of("itemId", id, "packId", box, "qtyPacks", 1, "freePacks", 0, "rate", "500", "gstRate", "12", "batchNo", "G" + run,
                "expiry", "2030-06", "mrp", "70", "mrpPackId", pack(item, "Strip"))))));
        ok(send("POST", "/api/stock/issue", "pat.pharmacist", Map.of("locationId", loc, "itemId", id, "batchId", later, "qty", 10)));

        // levels: refusals, then 200 / order up to 400 in boxes
        assertThat(send("PUT", "/api/stock-items/" + id + "/reorder-level", "pat.pharmacist", Map.of("minUnits", 200, "targetUnits", 100, "orderPackId", box)).raw())
            .contains("target-below-min");
        assertThat(send("PUT", "/api/stock-items/" + id + "/reorder-level", "nina.nurse", Map.of("minUnits", 200, "targetUnits", 400, "orderPackId", box)).status()).isEqualTo(403);
        var level = ok(send("PUT", "/api/stock-items/" + id + "/reorder-level", "pat.pharmacist", Map.of("minUnits", 200, "targetUnits", 400, "orderPackId", box))).body();
        assertThat(level.get("orderPackName").asString()).isEqualTo("Box");

        // usable stock: 30 + 10 + 100 = 140 (the expired 10 does not count) → low; 260 to reach 400 → 3 boxes
        JsonNode line = null, group = null;
        for (var g : ok(send("GET", "/api/stock/reorder-list", "pat.pharmacist", null)).body())
            for (var l : g.get("lines")) if (l.get("itemId").asString().equals(id)) { line = l; group = g; }
        assertThat(line).isNotNull();
        assertThat(line.get("onHand").asLong()).isEqualTo(140);
        assertThat(line.get("orderPacks").asInt()).isEqualTo(3);
        assertThat(line.get("used30Days").asLong()).isEqualTo(10);
        assertThat(line.get("lastRate").asString()).isEqualTo("500.00");
        assertThat(group.get("supplierName").asString()).isEqualTo("Reorder Pharma " + run);
        assertThat(group.get("supplierPhone").asString()).isEqualTo("9822012345");

        // alerts: low stock, the batch expiring this month, the expired one outside quarantine; a nurse can read them
        var alerts = ok(send("GET", "/api/stock/alerts", "nina.nurse", null)).body();
        assertThat(alerts.get("expiryAlertDays").asInt()).isEqualTo(90);
        assertThat(alerts.get("lowStock").findValuesAsString("itemId")).contains(id);
        JsonNode exp = null, gone = null;
        for (var e : alerts.get("expiring")) if (e.get("batchId").asString().equals(soon)) exp = e;
        for (var e : alerts.get("expired")) if (e.get("batchId").asString().equals(old)) gone = e;
        assertThat(exp).isNotNull();
        assertThat(exp.get("daysLeft").asLong()).isEqualTo(21);
        assertThat(gone).isNotNull();
        assertThat(gone.get("daysLeft").asLong()).isNegative();
        assertThat(alerts.get("expiring").findValuesAsString("batchId")).doesNotContain(later);

        // the alert window is the hospital's setting
        ok(send("PUT", "/api/pharmacy-setting", "ajay.admin", Map.of("returnWindowDays", 7, "expiryAlertDays", 14)));
        assertThat(ok(send("GET", "/api/stock/alerts", "pat.pharmacist", null)).body().get("expiring").findValuesAsString("batchId")).doesNotContain(soon);
        assertThat(send("PUT", "/api/pharmacy-setting", "ajay.admin", Map.of("returnWindowDays", 7, "expiryAlertDays", 3)).status()).isEqualTo(400);

        // above the level it leaves the list; level 0 switches it off
        ok(send("PUT", "/api/stock-items/" + id + "/reorder-level", "pat.pharmacist", Map.of("minUnits", 100, "targetUnits", 300, "orderPackId", box)));
        assertThat(ok(send("GET", "/api/stock/reorder-list", "pat.pharmacist", null)).body().findValuesAsString("itemId")).doesNotContain(id);
        ok(send("PUT", "/api/stock-items/" + id + "/reorder-level", "pat.pharmacist", Map.of("minUnits", 0, "targetUnits", 0, "orderPackId", box)));
        assertThat(ok(send("GET", "/api/stock/reorder-levels", "pat.pharmacist", null)).body().findValuesAsString("itemId")).doesNotContain(id);
    }
}
