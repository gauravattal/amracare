package in.amracare.ipd;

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

/** DEV-054 done-when: a scan lowers stock and adds the patient's charge line in one transaction (handbook 9an). */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class ConsumablesIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired TestClock.Settable clock;
    @Autowired in.amracare.numbering.NumberSeries numbers;
    final HttpClient http = HttpClient.newBuilder().executor(Executors.newFixedThreadPool(16)).build();
    final JsonMapper json = JsonMapper.builder().build();
    static final String A = TestData.FACILITY_A.toString();
    final String run = UUID.randomUUID().toString().substring(0, 6).toUpperCase(Locale.ROOT);
    static JdbcClient app;
    static int phone;

    @BeforeEach void setUp() {
        TestData.ensureSeeded();
        for (var s : Map.of("mrn", "TA1", "mrn-temp", "TT1").entrySet()) {
            try { numbers.configure(TestData.TENANT_A, TestData.FACILITY_A, s.getKey(), s.getValue()); }
            catch (in.amracare.shared.UserError e) { if (!e.code().equals("series-exists")) throw e; }
        }
        clock.setIst(LocalDateTime.of(2027, 3, 8, 10, 0));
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

    /** An admitted patient in a fresh ward; returns the admission id. */
    String admitted(String name) throws Exception {
        String charge = id(ok(send("POST", "/api/charge-items", "ajay.admin", Map.of("code", "CB" + run + phone, "name", "Cons bed " + run + phone, "kind", "ROOM", "price", "0", "taxCategory", "EXEMPT"))).body());   // bed days at ₹0: the totals here are consumables
        String cls = id(ok(send("POST", "/api/bed-classes", "ajay.admin", Map.of("name", "Cons " + run + phone, "chargeItemId", charge))).body());
        String w = id(ok(send("POST", "/api/wards", "ajay.admin", Map.of("name", "Cons ward " + run + phone, "kind", "GENERAL"))).body());
        String bed = id(ok(send("POST", "/api/wards/" + w + "/beds", "ajay.admin", Map.of("bedClassId", cls, "codes", List.of("C1")))).body().get("beds").get(0));
        String doc = id(ok(send("POST", "/api/doctors", "ajay.admin", Map.of("fullName", "Dr. Cons " + run + phone, "specialty", "General Medicine"))).body());
        String p = id(ok(send("POST", "/api/patients", "rita.reception", Map.of("fullName", name + " " + run, "sex", "FEMALE", "ageYears", 40,
            "phone", "98072" + String.format("%05d", (System.nanoTime() / 1000 + ++phone) % 100000), "confirmedNew", true))).body());
        return id(ok(send("POST", "/api/admissions", "rita.reception", Map.of("patientId", p, "bedId", bed, "doctorId", doc, "reason", "Observation"))).body());
    }

    record Gloves(String item, String pairCode, String boxCode, String older, String newer) {}
    /** Gloves: a pair (barcode) and a box of 50 (barcode); MRP per box ₹250 (older batch) and ₹300 (newer), so ₹5 and ₹6 a pair. */
    Gloves gloves() throws Exception {
        String pair = "8907" + (100000 + new Random().nextInt(899999)), box = "8908" + (100000 + new Random().nextInt(899999));
        var g = ok(send("POST", "/api/stock-items", "pat.pharmacist", Map.of("name", "Gloves " + run, "kind", "CONSUMABLE", "baseUnit", "PAIR", "allowLoose", true,
            "gstRate", 12, "hsnCode", "4015", "packs", List.of(Map.of("name", "Pair", "units", 1, "barcode", pair), Map.of("name", "Box", "units", 50, "barcode", box))))).body();
        String boxPack = null;
        for (var p : g.get("packs")) if (p.get("name").asString().equals("Box")) boxPack = id(p);
        String older = batch(id(g), "2027-06", "250", boxPack), newer = batch(id(g), "2028-01", "300", boxPack);
        return new Gloves(id(g), pair, box, older, newer);
    }
    String batch(String item, String expiry, String mrp, String pack) throws Exception {
        String no = "G" + UUID.randomUUID().toString().substring(0, 7).toUpperCase(Locale.ROOT);
        var b = ok(send("POST", "/api/stock-items/" + item + "/batches", "pat.pharmacist", Map.of("batchNo", no, "expiry", expiry, "mrp", mrp, "mrpPackId", pack))).body();
        for (var x : b.get("batches")) if (x.get("batchNo").asString().equals(no)) return id(x);
        throw new AssertionError(no);
    }
    String wardStore() throws Exception {
        return id(ok(send("POST", "/api/stock-locations", "ajay.admin", Map.of("name", "Ward store " + UUID.randomUUID().toString().substring(0, 8), "kind", "WARD"))).body());
    }
    void receive(String loc, String batch, long qty) throws Exception {
        ok(send("POST", "/api/stock/receive", "pat.pharmacist", Map.of("locationId", loc, "batchId", batch, "qty", qty, "unitCost", "4", "reason", "Ward stock")));
    }
    long balance(String loc, String batch) {
        return app.sql("SELECT coalesce(sum(qty_units), 0) FROM stock_balance WHERE location_id = ?::uuid AND batch_id = ?::uuid").params(loc, batch).query(Long.class).single();
    }
    /** Every bedside movement has its own charge line with the same units, and every consumable line has its movement. */
    void stockAndChargesAgree(String admission) {
        long movements = app.sql("SELECT coalesce(-sum(qty_units), 0) FROM stock_movement WHERE ref_id = ?::uuid AND ref_type IN ('bedside', 'bedside-undo')").param(admission).query(Long.class).single();
        long charged = app.sql("SELECT coalesce(sum(qty_units), 0) FROM ipd_charge WHERE admission_id = ?::uuid AND kind = 'CONSUMABLE'").param(admission).query(Long.class).single();
        assertThat(charged).isEqualTo(movements);
        assertThat(app.sql("""
            SELECT count(*) FROM stock_movement m WHERE m.ref_id = ?::uuid AND m.ref_type IN ('bedside', 'bedside-undo')
               AND NOT EXISTS (SELECT 1 FROM ipd_charge c WHERE c.movement_id = m.id AND c.qty_units = -m.qty_units)""").param(admission).query(Long.class).single()).isZero();
        assertThat(app.sql("SELECT count(*) FROM ipd_charge c WHERE c.admission_id = ?::uuid AND c.kind = 'CONSUMABLE' AND NOT EXISTS (SELECT 1 FROM stock_movement m WHERE m.id = c.movement_id)")
            .param(admission).query(Long.class).single()).isZero();
    }

    static tools.jackson.databind.node.ArrayNode consumables(JsonNode charges) {
        var out = JsonMapper.builder().build().createArrayNode();
        for (var l : charges.get("lines")) if (l.get("kind").asString().equals("CONSUMABLE")) out.add(l);
        return out;
    }

    @Test void aScanLowersStockAndChargesThePatientTogether() throws Exception {
        String adm = admitted("Lata Shende");
        Gloves g = gloves();
        String store = wardStore();
        receive(store, g.older(), 3);
        receive(store, g.newer(), 10);

        // five pairs scanned: the three of the older batch first (₹5 each), then two of the newer (₹6 each)
        var charges = ok(send("POST", "/api/admissions/" + adm + "/consumables", "nina.nurse", Map.of("locationId", store, "barcode", g.pairCode(), "qty", 5))).body();
        var lines = consumables(charges);
        assertThat(lines).hasSize(2);
        assertThat(lines.findValuesAsString("amount")).containsExactly("15.00", "12.00");
        assertThat(lines.get(0).get("qtyUnits").asLong()).isEqualTo(3);
        assertThat(lines.get(0).get("gstRate").asString()).isEqualTo("12");
        assertThat(lines.get(0).get("canUndo").asBoolean()).isTrue();
        assertThat(charges.get("total").asString()).isEqualTo("27.00");
        assertThat(balance(store, g.older())).isZero();
        assertThat(balance(store, g.newer())).isEqualTo(8);
        stockAndChargesAgree(adm);

        // refused scans change nothing: not enough stock, an unknown barcode, a medicine, nothing chosen
        assertThat(send("POST", "/api/admissions/" + adm + "/consumables", "nina.nurse", Map.of("locationId", store, "barcode", g.boxCode(), "qty", 1)).raw()).contains("stock-insufficient");
        assertThat(send("POST", "/api/admissions/" + adm + "/consumables", "nina.nurse", Map.of("locationId", store, "barcode", "0000000", "qty", 1)).raw()).contains("barcode-unknown");
        assertThat(send("POST", "/api/admissions/" + adm + "/consumables", "nina.nurse", Map.of("locationId", store, "qty", 1)).raw()).contains("consumable-pick");
        ok(send("POST", "/api/drugs/starter", "ajay.admin", null));
        ok(send("POST", "/api/stock-items/from-medicines", "pat.pharmacist", null));
        String medicine = app.sql("SELECT id::text FROM stock_item WHERE kind = 'MEDICINE' LIMIT 1").query(String.class).single();
        assertThat(send("POST", "/api/admissions/" + adm + "/consumables", "nina.nurse", Map.of("locationId", store, "itemId", medicine, "qty", 1)).raw()).contains("consumable-only");
        assertThat(balance(store, g.newer())).isEqualTo(8);
        assertThat(app.sql("SELECT count(*) FROM ipd_charge WHERE admission_id = ?::uuid AND kind = 'CONSUMABLE'").param(adm).query(Long.class).single()).isEqualTo(2);

        // picked by hand, in pairs; the pick list shows what is usable here
        var usable = ok(send("GET", "/api/bedside-stock?locationId=" + store + "&q=gloves%20" + run.toLowerCase(Locale.ROOT), "nina.nurse", null)).body();
        assertThat(usable.findValuesAsString("itemId")).containsExactly(g.item());
        assertThat(usable.get(0).get("available").asLong()).isEqualTo(8);
        ok(send("POST", "/api/admissions/" + adm + "/consumables", "nina.nurse", Map.of("locationId", store, "itemId", g.item(), "qty", 2)));
        assertThat(balance(store, g.newer())).isEqualTo(6);

        // a scan made by mistake is undone: the stock goes back to the batch it came from and the lines are reversed
        String firstGroup = lines.get(0).get("groupId").asString();
        var undone = ok(send("POST", "/api/admissions/" + adm + "/consumables/" + firstGroup + "/undo", "nina.nurse", Map.of("reason", "Scanned for the wrong bed"))).body();
        assertThat(undone.get("total").asString()).isEqualTo("12.00");
        assertThat(balance(store, g.older())).isEqualTo(3);
        assertThat(balance(store, g.newer())).isEqualTo(8);
        assertThat(send("POST", "/api/admissions/" + adm + "/consumables/" + firstGroup + "/undo", "nina.nurse", Map.of("reason", "Again")).raw()).contains("charge-undone");
        stockAndChargesAgree(adm);

        // after a day it cannot be undone; billing gives a credit instead
        String lastGroup = consumables(undone).get(2).get("groupId").asString();
        clock.setIst(LocalDateTime.of(2027, 3, 9, 10, 1));
        assertThat(send("POST", "/api/admissions/" + adm + "/consumables/" + lastGroup + "/undo", "nina.nurse", Map.of("reason", "Too late")).raw()).contains("undo-too-late");

        // a location being counted is frozen: the scan is refused and nothing is charged
        ok(send("POST", "/api/stock-counts", "pat.pharmacist", Map.of("locationId", store)));
        long before = app.sql("SELECT count(*) FROM ipd_charge WHERE admission_id = ?::uuid AND kind = 'CONSUMABLE'").param(adm).query(Long.class).single();
        assertThat(send("POST", "/api/admissions/" + adm + "/consumables", "nina.nurse", Map.of("locationId", store, "barcode", g.pairCode(), "qty", 1)).raw()).contains("location-counting");
        assertThat(app.sql("SELECT count(*) FROM ipd_charge WHERE admission_id = ?::uuid AND kind = 'CONSUMABLE'").param(adm).query(Long.class).single()).isEqualTo(before);

        // who may: billing reads the charges; a doctor neither scans nor reads them
        ok(send("GET", "/api/admissions/" + adm + "/charges", "bina.billing", null));
        assertThat(send("POST", "/api/admissions/" + adm + "/consumables", "dev.doctor", Map.of("locationId", store, "barcode", g.pairCode(), "qty", 1)).status()).isEqualTo(403);
        assertThat(send("POST", "/api/admissions/" + adm + "/consumables", "bina.billing", Map.of("locationId", store, "barcode", g.pairCode(), "qty", 1)).status()).isEqualTo(403);

        // charge lines are insert-only for the app
        assertThat(catchThrowable(() -> app.sql("UPDATE ipd_charge SET amount_paise = 0 WHERE admission_id = ?::uuid").param(adm).update())).isNotNull();
        assertThat(catchThrowable(() -> app.sql("DELETE FROM ipd_charge WHERE admission_id = ?::uuid").param(adm).update())).isNotNull();
    }

    @Test void thirtyNursesScanningAtOnceNeverSplitStockFromCharges() throws Exception {
        String adm1 = admitted("Parallel One"), adm2 = admitted("Parallel Two");
        Gloves g = gloves();
        String store = wardStore();
        receive(store, g.older(), 12);
        receive(store, g.newer(), 8);
        var pool = Executors.newFixedThreadPool(30);
        var start = new CountDownLatch(1);
        List<Future<Res>> tries = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            String adm = i % 2 == 0 ? adm1 : adm2;
            tries.add(pool.submit(() -> { start.await();
                return send("POST", "/api/admissions/" + adm + "/consumables", "nina.nurse", Map.of("locationId", store, "barcode", g.pairCode(), "qty", 1)); }));
        }
        start.countDown();
        int done = 0, short_ = 0;
        for (var f : tries) {
            Res r = f.get(60, TimeUnit.SECONDS);
            if (r.status() == 200) done++;
            else { assertThat(r.raw()).contains("stock-insufficient"); short_++; }
        }
        pool.shutdown();
        assertThat(done).isEqualTo(20);
        assertThat(short_).isEqualTo(10);
        assertThat(balance(store, g.older()) + balance(store, g.newer())).isZero();
        stockAndChargesAgree(adm1);
        stockAndChargesAgree(adm2);
        long amount = app.sql("SELECT sum(amount_paise) FROM ipd_charge WHERE admission_id IN (?::uuid, ?::uuid) AND kind = 'CONSUMABLE'").params(adm1, adm2).query(Long.class).single();
        assertThat(amount).isEqualTo(12 * 500 + 8 * 600);
    }
}
