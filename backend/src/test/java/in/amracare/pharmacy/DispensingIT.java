package in.amracare.pharmacy;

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
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.context.bean.override.mockito.MockReset;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.time.temporal.TemporalAdjusters;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/** DEV-037 done-when: EC-24 and EC-25 pass; the H1 register prints; EC-19 alerts after a change. */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class DispensingIT extends DatabaseIT {
    @LocalServerPort int port;
    @MockitoBean(reset = MockReset.NONE) in.amracare.documents.Documents documents;   // no Gotenberg here
    @Autowired TestClock.Settable clock;
    @Autowired NumberSeries numbers;
    final HttpClient http = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    static final LocalDate MON = LocalDate.now(ZoneId.of("Asia/Kolkata")).with(TemporalAdjusters.next(DayOfWeek.MONDAY)).plusWeeks(9);
    static final String A = TestData.FACILITY_A.toString();
    static int phone = 0;
    static JdbcClient app;
    final String run = UUID.randomUUID().toString().substring(0, 6).toUpperCase(Locale.ROOT);

    @BeforeEach void setUp() throws Exception {
        TestData.ensureSeeded();
        for (var s : Map.of("mrn", "TA1", "mrn-temp", "TT1").entrySet()) {
            try { numbers.configure(TestData.TENANT_A, TestData.FACILITY_A, s.getKey(), s.getValue()); }
            catch (UserError e) { if (!e.code().equals("series-exists")) throw e; }
        }
        clock.setIst(MON.atTime(10, 5));
        if (app == null) app = JdbcClient.create(new SingleConnectionDataSource(DatabaseIT.jdbcUrl(), "amracare_app", "amracare", true));
        app.sql("SELECT set_config('app.tenant_id', ?, false)").param(TestData.TENANT_A.toString()).query(String.class).single();
        org.mockito.Mockito.when(documents.prescription(org.mockito.ArgumentMatchers.any(in.amracare.documents.RxSheet.class),
                org.mockito.ArgumentMatchers.any(in.amracare.shared.Lang.class)))
            .thenAnswer(i -> new in.amracare.documents.RenderedDocument("%PDF-stand-in".getBytes(), "prescription", 2,
                ((in.amracare.shared.Lang) i.getArgument(1)).code(), "b".repeat(64)));
        ok(send("POST", "/api/drugs/starter", "ajay.admin", null));
        ok(send("POST", "/api/stock-items/from-medicines", "pat.pharmacist", null));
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
    Res ok(Res r) { assertThat(r.status()).as(r.raw()).isBetween(200, 204); return r; }

    String session() throws Exception {
        var d = ok(send("POST", "/api/doctors", "ajay.admin", Map.of("fullName", "Dr. Disp " + run, "specialty", "General Medicine", "registrationNumber", "MMC-" + run)));
        var r = ok(send("POST", "/api/schedule-rules", "ajay.admin", Map.of("doctorId", d.body().get("id").asString(), "facilityId", A,
            "weekday", MON.getDayOfWeek().getValue(), "start", "10:00", "end", "13:00", "slotMinutes", 10, "validFrom", MON.toString())));
        return "R:" + r.body().get("id").asString() + ":" + MON;
    }
    String visit() throws Exception {
        String p = ok(send("POST", "/api/patients", "rita.reception", Map.of("fullName", "Sunita Disp " + run, "sex", "FEMALE", "ageYears", 40,
            "phone", "98040" + String.format("%05d", (System.nanoTime() / 1000 + ++phone) % 100000), "confirmedNew", true))).body().get("id").asString();
        String t = ok(send("POST", "/api/queue/tokens", "rita.reception", Map.of("sessionKey", session(), "patientId", p))).body().get("id").asString();
        return ok(send("POST", "/api/encounters", "dev.doctor", Map.of("tokenId", t))).body().get("id").asString();
    }
    String drug(String label) throws Exception {
        for (var d : ok(send("GET", "/api/drugs?limit=50&q=" + URLEncoder.encode(label.split(" ")[0], StandardCharsets.UTF_8), "dev.doctor", null)).body())
            if (d.get("label").asString().equals(label)) return d.get("id").asString();
        throw new AssertionError(label);
    }
    JsonNode stockItemFor(String drugId, String q) throws Exception {
        for (var i : ok(send("GET", "/api/stock-items?limit=50&q=" + URLEncoder.encode(q, StandardCharsets.UTF_8), "pat.pharmacist", null)).body())
            if (!i.get("drugId").isNull() && i.get("drugId").asString().equals(drugId)) return i;
        throw new AssertionError(drugId);
    }
    static String pack(JsonNode item, String name) {
        for (var p : item.get("packs")) if (p.get("name").asString().equals(name)) return p.get("id").asString();
        throw new AssertionError(name);
    }
    String batch(JsonNode item, String no, String expiry, String mrp) throws Exception {
        var b = ok(send("POST", "/api/stock-items/" + item.get("id").asString() + "/batches", "pat.pharmacist",
            Map.of("batchNo", no, "expiry", expiry, "mrp", mrp, "mrpPackId", item.get("packs").get(0).get("id").asString()))).body();
        for (var x : b.get("batches")) if (x.get("batchNo").asString().equals(no)) return x.get("id").asString();
        throw new AssertionError(no);
    }
    void receive(String loc, String batch, long qty) throws Exception {
        ok(send("POST", "/api/stock/receive", "pat.pharmacist", Map.of("locationId", loc, "batchId", batch, "qty", qty, "reason", "Opening stock")));
    }
    long balance(String loc, String batch) {
        return app.sql("SELECT coalesce(sum(qty_units), 0) FROM stock_balance WHERE location_id = ?::uuid AND batch_id = ?::uuid").params(loc, batch).query(Long.class).single();
    }
    static Map<String, Object> rxItem(String drugId, String dose, String freq, Integer days) {
        var m = new HashMap<String, Object>(Map.of("drugId", drugId, "dose", dose, "frequency", freq, "timing", "AFTER_FOOD"));
        if (days != null) m.put("durationDays", days);
        return m;
    }
    static Map<String, Object> line(Integer rxLine, String item, String batch, long qty, String reason) {
        var m = new HashMap<String, Object>(Map.of("itemId", item, "qty", qty));
        if (rxLine != null) m.put("rxLine", rxLine);
        if (batch != null) m.put("batchId", batch);
        if (reason != null) m.put("substitutionReason", reason);
        return m;
    }
    Res dispense(String rx, Integer version, String loc, List<Map<String, Object>> lines) throws Exception {
        var m = new HashMap<String, Object>(Map.of("locationId", loc, "lines", lines));
        if (rx != null) m.put("prescriptionId", rx);
        if (version != null) m.put("version", version);
        return send("POST", "/api/dispensations", "pat.pharmacist", m);
    }

    @Test void dispenseAgainstTheNewestPrescriptionWithBatchesPricesAndTheH1Register() throws Exception {
        // amoxicillin is Schedule H1 here; paracetamol is not scheduled
        String amoxDrug = drug("Amoxicillin 500 mg capsule"), pcmDrug = drug("Paracetamol 650 mg tablet");
        var amox = stockItemFor(amoxDrug, "Amoxicillin");
        var change = new HashMap<String, Object>(Map.of("drugId", amoxDrug, "name", amox.get("name").asString(), "kind", "MEDICINE", "baseUnit", "CAPSULE",
            "allowLoose", true, "schedule", "H1", "hsnCode", "3004", "gstRate", 5, "version", amox.get("version").asInt()));
        amox = ok(send("PUT", "/api/stock-items/" + amox.get("id").asString(), "pat.pharmacist", change)).body();
        var pcm = stockItemFor(pcmDrug, "Paracetamol 650");
        String amoxId = amox.get("id").asString(), pcmId = pcm.get("id").asString();
        String loc = ok(send("POST", "/api/stock-locations", "ajay.admin", Map.of("name", "Counter " + run, "kind", "DISPENSARY"))).body().get("id").asString();
        String soon = batch(amox, "S" + run, MON.plusMonths(1).toString().substring(0, 7), "70"), later = batch(amox, "L" + run, "2030-01", "75"),
            recalled = batch(amox, "R" + run, "2030-02", "70"), pcmBatch = batch(pcm, "P" + run, "2030-03", "30");
        receive(loc, soon, 10); receive(loc, later, 30); receive(loc, recalled, 20); receive(loc, pcmBatch, 100);

        // the doctor signs: amoxicillin 1 capsule three times a day for 5 days, paracetamol when needed
        String enc = visit();
        var signed = ok(send("POST", "/api/encounters/" + enc + "/prescription", "dev.doctor", Map.of("items",
            List.of(rxItem(amoxDrug, "1", "TDS", 5), rxItem(pcmDrug, "1", "SOS", 3)), "sign", true, "baseVersion", 0))).body();
        String rx = signed.get("id").asString();
        int v = signed.get("signed").get("version").asInt();

        // the queue shows it with the course worked out
        JsonNode q = null;
        for (var r : ok(send("GET", "/api/dispense-queue?day=" + MON, "pat.pharmacist", null)).body()) if (r.get("prescriptionId").asString().equals(rx)) q = r;
        assertThat(q).isNotNull();
        assertThat(q.get("patientName").asString()).isEqualTo("Sunita Disp " + run);
        assertThat(q.get("lines").get(0).get("stockItemId").asString()).isEqualTo(amoxId);
        assertThat(q.get("lines").get(0).get("suggestedQty").asLong()).isEqualTo(15);
        assertThat(q.get("lines").get(1).get("suggestedQty").isNull()).isTrue();
        assertThat(q.get("changedAfterDispensing").asBoolean()).isFalse();
        assertThat(send("GET", "/api/dispense-queue?day=" + MON, "nina.nurse", null).status()).isEqualTo(403);

        // refusals: an old or missing version, an H1 item without its line, a recalled batch (EC-24), a substitute without a reason
        assertThat(dispense(rx, null, loc, List.of(line(1, amoxId, null, 15, null))).raw()).contains("rx-changed");
        assertThat(dispense(null, null, loc, List.of(line(null, amoxId, null, 15, null))).raw()).contains("rx-required");
        ok(send("POST", "/api/stock-batches/" + recalled + "/recall", "pat.pharmacist", Map.of("reason", "Manufacturer recall " + run)));
        assertThat(balance(loc, recalled)).isZero();   // moved to quarantine
        assertThat(dispense(rx, v, loc, List.of(line(1, amoxId, recalled, 5, null))).raw()).contains("batch-recalled");
        assertThat(send("POST", "/api/stock-batches/" + recalled + "/recall", "pat.pharmacist", Map.of("reason", "again")).raw()).contains("batch-recalled");
        var cetirizine = stockItemFor(drug("Cetirizine 10 mg tablet"), "Cetirizine");
        assertThat(dispense(rx, v, loc, List.of(line(2, cetirizine.get("id").asString(), null, 1, null))).raw()).contains("substitution-reason");
        assertThat(dispense(rx, v, loc, List.of(line(2, cetirizine.get("id").asString(), null, 1, "Out of stock"))).raw()).contains("substitute-differs");

        // EC-25 + FEFO: 15 capsules = 10 from the soonest batch (₹70 a strip) + 5 loose from the next (₹75 ÷ 10 = ₹7.50 each)
        var d = ok(dispense(rx, v, loc, List.of(line(1, amoxId, null, 15, null), line(2, pcmId, pcmBatch, 6, null)))).body();
        assertThat(d.get("number").asString()).startsWith("DSP/");
        var lines = d.get("lines");
        assertThat(lines).hasSize(3);
        assertThat(lines.get(0).get("batchNo").asString()).isEqualTo("S" + run);
        assertThat(lines.get(0).get("qty").asLong()).isEqualTo(10);
        assertThat(lines.get(0).get("price").asString()).isEqualTo("70.00");
        assertThat(lines.get(1).get("batchNo").asString()).isEqualTo("L" + run);
        assertThat(lines.get(1).get("price").asString()).isEqualTo("37.50");
        assertThat(lines.get(2).get("price").asString()).isEqualTo("18.00");      // 6 tablets at ₹30 ÷ 10
        assertThat(d.get("total").asString()).isEqualTo("125.50");
        assertThat(balance(loc, soon)).isZero();
        assertThat(balance(loc, later)).isEqualTo(25);

        // a substitute with the same ingredients, strength and form, with a reason
        var dolo = ok(send("POST", "/api/drugs", "ajay.admin", Map.of("genericName", "Paracetamol", "brandName", "Dolo" + run, "form", "TABLET",
            "strength", "650 mg", "doseUnit", "TABLET", "mgPerUnit", 650, "ingredients", List.of("paracetamol")))).body();
        ok(send("POST", "/api/stock-items/from-medicines", "pat.pharmacist", null));
        var doloItem = stockItemFor(dolo.get("id").asString(), "Dolo" + run);
        String doloBatch = batch(doloItem, "D" + run, "2030-04", "32");
        receive(loc, doloBatch, 20);
        var sub = ok(dispense(rx, v, loc, List.of(line(2, doloItem.get("id").asString(), null, 4, "Paracetamol 650 out of stock")))).body();
        assertThat(sub.get("lines").get(0).get("substitutedFor").asString()).contains("Paracetamol");

        // EC-19: the doctor changes it after dispensing → an alert; the old version is refused; dispensing the new one checks it
        ok(send("POST", "/api/encounters/" + enc + "/prescription", "dev.doctor", Map.of("items", List.of(rxItem(amoxDrug, "1", "BD", 5)), "sign", true,
            "baseVersion", v, "reason", "Reduce to twice a day")));
        JsonNode alert = null;
        for (int i = 0; i < 50 && alert == null; i++) {
            for (var a : ok(send("GET", "/api/dispense-alerts", "pat.pharmacist", null)).body()) if (a.get("prescriptionId").asString().equals(rx)) alert = a;
            if (alert == null) Thread.sleep(100);
        }
        assertThat(alert).as("an alert after the change").isNotNull();
        assertThat(alert.get("dispensedVersion").asInt()).isEqualTo(v);
        assertThat(alert.get("reason").asString()).isEqualTo("Reduce to twice a day");
        assertThat(dispense(rx, v, loc, List.of(line(1, amoxId, null, 1, null))).raw()).contains("rx-changed");
        var again = ok(send("GET", "/api/dispense-queue/" + rx, "pat.pharmacist", null)).body();
        assertThat(again.get("changedAfterDispensing").asBoolean()).isTrue();
        assertThat(again.get("lines").get(0).get("dispensedQty").asLong()).isEqualTo(15);
        ok(dispense(rx, again.get("version").asInt(), loc, List.of(line(1, amoxId, null, 1, null))));
        for (var a : ok(send("GET", "/api/dispense-alerts", "pat.pharmacist", null)).body()) assertThat(a.get("prescriptionId").asString()).isNotEqualTo(rx);

        // the Schedule H1 register: amoxicillin only, with patient, prescriber and batch; printable and escaped
        var h1 = ok(send("GET", "/api/h1-register?from=" + MON + "&to=" + MON, "omkar.owner", null)).body();
        List<JsonNode> mine = new ArrayList<>();
        for (var r : h1) if (r.get("patientName").asString().equals("Sunita Disp " + run)) mine.add(r);
        assertThat(mine).hasSize(3);   // 10 + 5, then 1 after the change
        assertThat(mine.get(0).get("itemName").asString()).isEqualTo(amox.get("name").asString());
        assertThat(mine.get(0).get("doctorName").asString()).isEqualTo("Dr. Disp " + run);
        assertThat(mine.get(0).get("doctorRegNo").asString()).isEqualTo("MMC-" + run);
        var page = raw("GET", "/api/h1-register/print?from=" + MON + "&to=" + MON, "pat.pharmacist", null);
        assertThat(page.headers().firstValue("Content-Type").orElse("")).startsWith("text/html");
        assertThat(page.body()).contains("Schedule H1 register").contains("Sunita Disp " + run).contains("S" + run).contains("MMC-" + run);
        assertThat(send("GET", "/api/h1-register?from=" + MON + "&to=" + MON, "rita.reception", null).status()).isEqualTo(403);

        // dispensations are insert-only
        assertThat(org.assertj.core.api.Assertions.catchThrowable(() -> app.sql("UPDATE dispensation_line SET price_paise = 0 WHERE item_id = ?::uuid").param(amoxId).update()))
            .isNotNull();
    }

    @Test void expiredStockIsQuarantinedAndWrittenOffOnlyWithApproval() throws Exception {
        var item = ok(send("POST", "/api/stock-items", "pat.pharmacist", Map.of("name", "Bandage roll " + run, "kind", "CONSUMABLE", "baseUnit", "PIECE",
            "allowLoose", false, "gstRate", 12, "packs", List.of(Map.of("name", "Pack", "units", 10))))).body();
        String id = item.get("id").asString();
        String loc = ok(send("POST", "/api/stock-locations", "ajay.admin", Map.of("name", "Ward " + run, "kind", "WARD"))).body().get("id").asString();
        String old = batch(item, "E" + run, MON.toString().substring(0, 7), "50"), fresh = batch(item, "F" + run, "2030-01", "50");
        receive(loc, old, 20); receive(loc, fresh, 20);

        // EC-25: not sold loose → 7 is refused, 10 is fine; priced at the pack's MRP
        assertThat(dispense(null, null, loc, List.of(line(null, id, fresh, 7, null))).raw()).contains("not-whole-packs");
        assertThat(ok(dispense(null, null, loc, List.of(line(null, id, fresh, 10, null)))).body().get("total").asString()).isEqualTo("50.00");

        // next month the old batch has expired: refused at scan (EC-24), then moved to quarantine
        clock.setIst(MON.plusMonths(1).withDayOfMonth(2).atTime(9, 0));
        assertThat(dispense(null, null, loc, List.of(line(null, id, old, 10, null))).raw()).contains("batch-expired");
        var q = ok(send("POST", "/api/stock/quarantine-expired", "pat.pharmacist", null)).body();
        assertThat(q.get("units").asLong()).isGreaterThanOrEqualTo(20);
        assertThat(balance(loc, old)).isZero();
        String quarantine = app.sql("SELECT id::text FROM stock_location WHERE facility_id = ?::uuid AND kind = 'QUARANTINE'").param(A).query(String.class).single();
        assertThat(balance(quarantine, old)).isEqualTo(20);
        assertThat(dispense(null, null, quarantine, List.of(line(null, id, old, 10, null))).raw()).contains("location-quarantine");
        assertThat(send("POST", "/api/stock/transfer", "pat.pharmacist", Map.of("fromLocationId", quarantine, "toLocationId", loc, "batchId", old, "qty", 10)).raw())
            .contains("location-quarantine");

        // a write-off waits for approval by someone else with STOCK_APPROVE
        var w = ok(send("POST", "/api/write-offs", "pat.pharmacist", Map.of("locationId", quarantine, "batchId", old, "qty", 20, "reason", "Expired " + run))).body();
        assertThat(w.get("status").asString()).isEqualTo("PENDING");
        assertThat(balance(quarantine, old)).isEqualTo(20);
        String wid = w.get("id").asString();
        assertThat(send("POST", "/api/write-offs/" + wid + "/decide", "pat.pharmacist", Map.of("approve", true)).status()).isEqualTo(403);
        var done = ok(send("POST", "/api/write-offs/" + wid + "/decide", "ajay.admin", Map.of("approve", true, "note", "Seen the strips"))).body();
        assertThat(done.get("status").asString()).isEqualTo("APPROVED");
        assertThat(balance(quarantine, old)).isZero();
        assertThat(send("POST", "/api/write-offs/" + wid + "/decide", "omkar.owner", Map.of("approve", false)).raw()).contains("write-off-decided");
        assertThat(app.sql("SELECT count(*) FROM stock_movement WHERE batch_id = ?::uuid AND kind = 'WRITE_OFF' AND qty_units = -20").param(old).query(Long.class).single())
            .isEqualTo(1);
        var w2 = ok(send("POST", "/api/write-offs", "pat.pharmacist", Map.of("locationId", loc, "batchId", fresh, "qty", 5, "reason", "Damaged"))).body();
        assertThat(ok(send("POST", "/api/write-offs/" + w2.get("id").asString() + "/decide", "omkar.owner", Map.of("approve", false))).body().get("status").asString())
            .isEqualTo("REJECTED");
        assertThat(balance(loc, fresh)).isEqualTo(10);
        assertThat(send("POST", "/api/write-offs", "pat.pharmacist", Map.of("locationId", loc, "batchId", fresh, "qty", 11, "reason", "x")).raw()).contains("stock-insufficient");
    }
}
