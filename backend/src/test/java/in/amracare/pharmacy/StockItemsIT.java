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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** DEV-034 done-when: strip and loose units convert correctly, through the API and the database. */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class StockItemsIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired TestClock.Settable clock;
    final HttpClient http = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    static final String A = TestData.FACILITY_A.toString();
    static JdbcClient app;

    @BeforeEach void setUp() throws Exception {
        TestData.ensureSeeded();
        clock.setIst(LocalDateTime.of(2027, 3, 10, 11, 0));
        if (app == null) app = JdbcClient.create(new SingleConnectionDataSource(DatabaseIT.jdbcUrl(), "amracare_app", "amracare", true));
        app.sql("SELECT set_config('app.tenant_id', ?, false)").param(TestData.TENANT_A.toString()).query(String.class).single();
        ok(send("POST", "/api/drugs/starter", "ajay.admin", null));
        var r = ok(send("POST", "/api/stock-items/from-medicines", "pat.pharmacist", null)).body();
        assertThat(r.get("added").asInt() + r.get("alreadyThere").asInt()).isGreaterThanOrEqualTo(41);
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
    JsonNode convert(String itemId, long qty, String packId, String batchId) throws Exception {
        String q = "/api/stock-items/" + itemId + "/convert?qty=" + qty + (packId == null ? "" : "&packId=" + packId) + (batchId == null ? "" : "&batchId=" + batchId);
        return ok(send("GET", q, "pat.pharmacist", null)).body();
    }
    static String parts(JsonNode c) {
        StringJoiner j = new StringJoiner(", ");
        for (var p : c.get("parts")) j.add(p.get("count").asLong() + " " + (p.get("pack").isNull() ? "loose" : p.get("pack").asString()));
        return j.toString();
    }

    @Test void stripsBoxesAndLooseTabletsConvertAndArePricedFromTheBatchMrp() throws Exception {
        var amox = item("Amoxicillin 500 mg capsule");
        assertThat(amox.get("baseUnit").asString()).isEqualTo("CAPSULE");
        assertThat(amox.get("allowLoose").asBoolean()).isTrue();
        assertThat(amox.get("hsnCode").asString()).isEqualTo("3004");
        assertThat(amox.get("packs").findValuesAsString("name")).containsExactly("Strip", "Box");
        String id = amox.get("id").asString(), strip = pack(amox, "Strip"), box = pack(amox, "Box");

        assertThat(convert(id, 3, box, null).get("units").asLong()).isEqualTo(300);
        assertThat(convert(id, 4, strip, null).get("units").asLong()).isEqualTo(40);
        var c = convert(id, 146, null, null);
        assertThat(parts(c)).isEqualTo("1 Box, 4 Strip, 6 loose");
        assertThat(c.get("whole").asBoolean()).isTrue();

        // a batch: MRP printed on the strip; loose capsules at MRP ÷ 10, never above MRP
        var withBatch = ok(send("POST", "/api/stock-items/" + id + "/batches", "pat.pharmacist",
            Map.of("batchNo", "am2701x", "expiry", "2028-06", "mrp", "71.50", "mrpPackId", strip, "manufacturer", "Example Pharma"))).body();
        JsonNode batch = null;   // other tests may have added batches of this item
        for (var b : withBatch.get("batches")) if (b.get("batchNo").asString().equals("AM2701X")) batch = b;
        assertThat(batch).isNotNull();
        assertThat(batch.get("batchNo").asString()).isEqualTo("AM2701X");
        assertThat(batch.get("expiryDate").asString()).isEqualTo("2028-06-30");
        assertThat(batch.get("expiryMonth").asString()).isEqualTo("2028-06");
        assertThat(batch.get("unitPrice").asString()).isEqualTo("7.15");
        var priced = convert(id, 13, null, batch.get("id").asString());
        assertThat(priced.get("price").asString()).isEqualTo("92.95");
        assertThat(convert(id, 2, strip, batch.get("id").asString()).get("price").asString()).isEqualTo("143.00");
        assertThat(send("POST", "/api/stock-items/" + id + "/batches", "pat.pharmacist",
            Map.of("batchNo", "AM2701X", "expiry", "2028-07", "mrp", "70", "mrpPackId", strip)).raw()).contains("batch-exists");
        assertThat(send("POST", "/api/stock-items/" + id + "/batches", "pat.pharmacist",
            Map.of("batchNo", "OLD1", "expiry", "2027-02", "mrp", "70", "mrpPackId", strip)).raw()).contains("batch-expired");
        assertThat(send("POST", "/api/stock-items/" + id + "/batches", "pat.pharmacist",
            Map.of("batchNo", "B1", "expiry", "2028-13", "mrp", "70", "mrpPackId", strip)).status()).isEqualTo(400);

        // a syrup bottle is never opened: whole bottles only
        var syrup = item("Paracetamol 250 mg/5 ml syrup");
        assertThat(syrup.get("baseUnit").asString()).isEqualTo("BOTTLE");
        assertThat(syrup.get("allowLoose").asBoolean()).isFalse();
        assertThat(convert(syrup.get("id").asString(), 3, null, null).get("whole").asBoolean()).isTrue();

        // a consumable with a box of 100 and no loose pieces below a pack of 5
        var gloves = ok(send("POST", "/api/stock-items", "pat.pharmacist", Map.of("name", "Examination gloves " + UUID.randomUUID().toString().substring(0, 4),
            "kind", "CONSUMABLE", "baseUnit", "PAIR", "allowLoose", false, "gstRate", 12, "hsnCode", "4015",
            "packs", List.of(Map.of("name", "Pack", "units", 5, "barcode", "8901" + (100000 + new Random().nextInt(899999))), Map.of("name", "Box", "units", 100))))).body();
        String g = gloves.get("id").asString();
        assertThat(convert(g, 7, null, null).get("whole").asBoolean()).isFalse();
        assertThat(parts(convert(g, 215, null, null))).isEqualTo("2 Box, 3 Pack");
        String barcode = gloves.get("packs").get(0).get("barcode").asString();
        assertThat(ok(send("GET", "/api/stock-items/by-barcode/" + barcode, "pat.pharmacist", null)).body().get("id").asString()).isEqualTo(g);
        assertThat(send("GET", "/api/stock-items/by-barcode/00000000", "pat.pharmacist", null).status()).isEqualTo(404);
    }

    @Test void theMasterIsKeptByThePharmacistAndAdminsAndNeverLosesItsUnits() throws Exception {
        var item = item("Cetirizine 10 mg tablet");
        String id = item.get("id").asString();
        var change = new HashMap<String, Object>(Map.of("drugId", item.get("drugId").asString(), "name", item.get("name").asString(), "kind", "MEDICINE",
            "baseUnit", "TABLET", "allowLoose", true, "schedule", "H", "hsnCode", "3004", "gstRate", 5, "version", item.get("version").asInt()));
        assertThat(send("PUT", "/api/stock-items/" + id, "dev.doctor", change).status()).isEqualTo(403);
        var changed = ok(send("PUT", "/api/stock-items/" + id, "pat.pharmacist", change)).body();
        assertThat(changed.get("schedule").asString()).isEqualTo("H");
        change.put("version", changed.get("version").asInt());
        change.put("baseUnit", "PIECE");
        assertThat(send("PUT", "/api/stock-items/" + id, "pat.pharmacist", change).raw()).contains("base-unit-fixed");
        assertThat(send("PUT", "/api/stock-items/" + id, "pat.pharmacist", Map.of("name", "x", "kind", "MEDICINE", "baseUnit", "TABLET",
            "allowLoose", true, "gstRate", 5, "version", 1)).raw()).contains("stock-item-changed");
        assertThat(send("POST", "/api/stock-items", "pat.pharmacist", Map.of("name", "Odd", "kind", "MEDICINE", "baseUnit", "TABLET",
            "allowLoose", true, "gstRate", 5, "packs", List.of(Map.of("name", "Strip", "units", 10)))).raw()).contains("medicine-needs-drug");
        assertThat(send("POST", "/api/stock-items/" + id + "/packs", "pat.pharmacist", Map.of("name", "Strip", "units", 10)).raw()).contains("pack-exists");
        var withPack = ok(send("POST", "/api/stock-items/" + id + "/packs", "pat.pharmacist", Map.of("name", "Strip of 15", "units", 15))).body();
        assertThat(withPack.get("packs").findValuesAsString("name")).containsExactly("Strip", "Strip of 15", "Box");
        for (var p : withPack.get("packs"))
            if (!p.get("name").asString().equals("Strip")) ok(send("PUT", "/api/stock-packs/" + p.get("id").asString(), "pat.pharmacist",
                Map.of("name", p.get("name").asString(), "active", false)));
        assertThat(send("PUT", "/api/stock-packs/" + pack(withPack, "Strip"), "pat.pharmacist", Map.of("name", "Strip", "active", false)).raw())
            .contains("last-pack");

        // locations: admins add them per branch; everyone with stock access reads them
        String name = "Ward 3 cabinet " + UUID.randomUUID().toString().substring(0, 4);
        var loc = ok(send("POST", "/api/stock-locations", "ajay.admin", Map.of("name", name, "kind", "WARD"))).body();
        assertThat(send("POST", "/api/stock-locations", "ajay.admin", Map.of("name", name.toUpperCase(Locale.ROOT), "kind", "WARD")).raw()).contains("location-exists");
        assertThat(ok(send("GET", "/api/stock-locations", "nina.nurse", null)).body().findValuesAsString("name")).contains(name);
        ok(send("PUT", "/api/stock-locations/" + loc.get("id").asString(), "ajay.admin", Map.of("name", name, "kind", "WARD", "active", false, "version", 1)));
        assertThat(ok(send("GET", "/api/stock-locations", "nina.nurse", null)).body().findValuesAsString("name")).doesNotContain(name);
        assertThat(send("GET", "/api/stock-items", "rita.reception", null).status()).isEqualTo(403);
        assertThat(send("POST", "/api/stock-locations", "nina.nurse", Map.of("name", "x", "kind", "WARD")).status()).isEqualTo(403);

        // the database keeps batches and base units as they are
        assertThatThrownBy(() -> app.sql("UPDATE stock_batch SET mrp_paise = 1").update()).rootCause().hasMessageContaining("permission denied");
        assertThatThrownBy(() -> app.sql("UPDATE stock_item SET base_unit = 'PIECE'").update()).rootCause().hasMessageContaining("permission denied");
        assertThatThrownBy(() -> app.sql("DELETE FROM stock_pack").update()).rootCause().hasMessageContaining("permission denied");
    }
}
