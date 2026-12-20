package in.amracare.billing;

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

/** DEV-040 done-when: EC-44 (rounding) and EC-45 (tax categories) on real bills; numbers, drafts, finals and cancelling. */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class BillingIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired TestClock.Settable clock;
    @Autowired in.amracare.numbering.NumberSeries numbers;
    final HttpClient http = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    static final String A = TestData.FACILITY_A.toString();
    static JdbcClient app;
    static int phone = 0;
    final String run = UUID.randomUUID().toString().substring(0, 6).toUpperCase(Locale.ROOT);

    @BeforeEach void setUp() {
        TestData.ensureSeeded();
        for (var s : Map.of("mrn", "TA1", "mrn-temp", "TT1").entrySet()) {
            try { numbers.configure(TestData.TENANT_A, TestData.FACILITY_A, s.getKey(), s.getValue()); }
            catch (in.amracare.shared.UserError e) { if (!e.code().equals("series-exists")) throw e; }
        }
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
    Res ok(Res r) { assertThat(r.status()).as(r.raw()).isBetween(200, 204); return r; }

    Map<String, String> charges() throws Exception {
        Map<String, String> m = new HashMap<>();
        for (var c : ok(send("GET", "/api/charge-items", "bina.billing", null)).body()) m.put(c.get("code").asString(), c.get("id").asString());
        return m;
    }
    String patient() throws Exception {
        return ok(send("POST", "/api/patients", "rita.reception", Map.of("fullName", "Bill Patient " + run, "sex", "MALE", "ageYears", 50,
            "phone", "98050" + String.format("%05d", (System.nanoTime() / 1000 + ++phone) % 100000), "confirmedNew", true))).body().get("id").asString();
    }
    JsonNode add(JsonNode bill, String charge, int qty, String discount, String token) throws Exception {
        var m = new HashMap<String, Object>(Map.of("chargeItemId", charge, "qty", qty, "version", bill.get("version").asInt()));
        if (discount != null) m.put("discount", discount);
        return ok(send("POST", "/api/bills/" + bill.get("id").asString() + "/charges", token, m)).body();
    }
    /** A medicine given to the patient: an item, batch and location through the API, the dispensing written as the pharmacy would. */
    String dispensed(String patient, long pricePaise) throws Exception {
        var item = ok(send("POST", "/api/stock-items", "pat.pharmacist", Map.of("name", "Bill caps " + run, "kind", "CONSUMABLE", "baseUnit", "CAPSULE",
            "allowLoose", true, "gstRate", 12, "hsnCode", "3004", "packs", List.of(Map.of("name", "Strip", "units", 10))))).body();
        var b = ok(send("POST", "/api/stock-items/" + item.get("id").asString() + "/batches", "pat.pharmacist",
            Map.of("batchNo", "BL" + run, "expiry", "2030-01", "mrp", "70", "mrpPackId", item.get("packs").get(0).get("id").asString()))).body();
        String batch = b.get("batches").get(0).get("id").asString();
        String loc = ok(send("POST", "/api/stock-locations", "ajay.admin", Map.of("name", "Bill store " + run, "kind", "DISPENSARY"))).body().get("id").asString();
        UUID d = UUID.randomUUID(), line = UUID.randomUUID();
        app.sql("""
            INSERT INTO dispensation (id, tenant_id, facility_id, number, patient_id, patient_name, location_id, total_paise, group_id, dispensed_at, dispensed_by, dispensed_name)
            VALUES (?, ?, ?, ?, ?::uuid, 'x', ?::uuid, ?, gen_random_uuid(), now() - interval '1 day', 'pat', 'Pat')""")
            .params(d, TestData.TENANT_A, TestData.FACILITY_A, "DSP/T/" + run, patient, loc, pricePaise).update();
        app.sql("""
            INSERT INTO dispensation_line (id, tenant_id, dispensation_id, line_no, item_id, item_name, schedule, batch_id, qty_units, price_paise)
            VALUES (?, ?, ?, 1, ?::uuid, ?, 'NONE', ?::uuid, 25, ?)""")
            .params(line, TestData.TENANT_A, d, item.get("id").asString(), "Bill caps " + run, batch, pricePaise).update();
        return line.toString();
    }

    @Test void billsAddUpWithTaxPerRateOneRoundOffAndGapFreeNumbers() throws Exception {
        // the charge master
        ok(send("POST", "/api/charge-items/starter", "ajay.admin", null));
        assertThat(ok(send("POST", "/api/charge-items/starter", "ajay.admin", null)).body().get("added").asInt()).isZero();
        var mine = ok(send("POST", "/api/charge-items", "ajay.admin", Map.of("code", "T-" + run, "name", "Test service " + run, "kind", "PROCEDURE",
            "price", "99.99", "taxCategory", "GST_5", "sacCode", "999312"))).body();
        assertThat(send("POST", "/api/charge-items", "ajay.admin", Map.of("code", "T2-" + run, "name", "test service " + run, "kind", "OTHER",
            "price", "1", "taxCategory", "EXEMPT")).raw()).contains("charge-exists");
        assertThat(send("POST", "/api/charge-items", "rita.reception", Map.of("code", "X-" + run, "name", "X " + run, "kind", "OTHER", "price", "1",
            "taxCategory", "EXEMPT")).status()).isEqualTo(403);
        assertThat(send("PUT", "/api/charge-items/" + mine.get("id").asString(), "ajay.admin", Map.of("code", "OTHER-" + run, "name", "Test service " + run,
            "kind", "PROCEDURE", "price", "99.99", "taxCategory", "GST_5", "version", 1)).raw()).contains("charge-code-fixed");
        var c = charges();

        // a draft: consultation (exempt), 7 copies at ₹10 (18%), a file folder ₹30 (12%), 3 × ₹99.99 less ₹0.50 (5%)
        String p = patient();
        var bill = ok(send("POST", "/api/bills", "bina.billing", Map.of("patientId", p))).body();
        assertThat(bill.get("status").asString()).isEqualTo("DRAFT");
        assertThat(bill.get("number").isNull()).isTrue();
        assertThat(send("POST", "/api/bills/" + bill.get("id").asString() + "/finalise", "bina.billing", Map.of("version", 1)).raw()).contains("bill-empty");
        bill = add(bill, c.get("OPD-CONSULT"), 1, null, "bina.billing");
        bill = add(bill, c.get("OTH-COPY"), 7, null, "bina.billing");
        bill = add(bill, c.get("OTH-FILE"), 1, null, "rita.reception");
        assertThat(send("POST", "/api/bills/" + bill.get("id").asString() + "/charges", "rita.reception",
            Map.of("chargeItemId", c.get("T-" + run), "qty", 3, "discount", "0.50", "version", bill.get("version").asInt())).status()).isEqualTo(403);
        assertThat(send("POST", "/api/bills/" + bill.get("id").asString() + "/charges", "bina.billing",
            Map.of("chargeItemId", c.get("T-" + run), "qty", 3, "discount", "300", "version", bill.get("version").asInt())).raw()).contains("discount-too-big");
        assertThat(send("POST", "/api/bills/" + bill.get("id").asString() + "/charges", "bina.billing",
            Map.of("chargeItemId", c.get("T-" + run), "qty", 3, "version", 1)).raw()).contains("bill-changed");
        bill = add(bill, c.get("T-" + run), 3, "0.50", "bina.billing");

        // EC-44 / EC-45: each line's parts, the summary per rate, one round-off
        var lines = bill.get("lines");
        assertThat(lines).hasSize(4);
        assertThat(lines.get(1).get("amount").asString()).isEqualTo("70.00");
        assertThat(lines.get(1).get("taxable").asString()).isEqualTo("59.32");
        assertThat(lines.get(1).get("cgst").asString()).isEqualTo("5.34");
        assertThat(lines.get(1).get("sgst").asString()).isEqualTo("5.34");
        assertThat(lines.get(2).get("taxable").asString()).isEqualTo("26.79");
        assertThat(lines.get(2).get("cgst").asString()).isEqualTo("1.61");
        assertThat(lines.get(2).get("sgst").asString()).isEqualTo("1.60");
        assertThat(lines.get(3).get("amount").asString()).isEqualTo("299.47");
        assertThat(lines.get(3).get("taxable").asString()).isEqualTo("285.21");
        Map<String, String> byRate = new TreeMap<>();
        for (var r : bill.get("taxSummary")) byRate.put(r.get("rate").asString(), r.get("amount").asString());
        assertThat(byRate).containsExactly(Map.entry("0", "300.00"), Map.entry("12", "30.00"), Map.entry("18", "70.00"), Map.entry("5", "299.47"));
        assertThat(bill.get("total").asString()).isEqualTo("699.47");
        assertThat(bill.get("roundOff").asString()).isEqualTo("-0.47");
        assertThat(bill.get("payable").asString()).isEqualTo("699.00");

        // a medicine given to the patient joins the bill at its GST rate; it can be on one bill only
        String med = dispensed(p, 17500);
        assertThat(ok(send("GET", "/api/bills/unbilled-medicines?patientId=" + p, "bina.billing", null)).body().findValuesAsString("dispensationLineId")).contains(med);
        bill = ok(send("POST", "/api/bills/" + bill.get("id").asString() + "/medicines", "bina.billing", Map.of("dispensationLineIds", List.of(med),
            "version", bill.get("version").asInt()))).body();
        var medLine = bill.get("lines").get(4);
        assertThat(medLine.get("source").asString()).isEqualTo("DISPENSE");
        assertThat(medLine.get("taxRate").asString()).isEqualTo("12");
        assertThat(medLine.get("taxable").asString()).isEqualTo("156.25");
        assertThat(medLine.get("hsnSac").asString()).isEqualTo("3004");
        assertThat(bill.get("payable").asString()).isEqualTo("874.00");   // 874.47 → round off −0.47
        var other = ok(send("POST", "/api/bills", "bina.billing", Map.of("patientId", p))).body();
        assertThat(send("POST", "/api/bills/" + other.get("id").asString() + "/medicines", "bina.billing", Map.of("dispensationLineIds", List.of(med),
            "version", other.get("version").asInt())).raw()).contains("already-billed");
        assertThat(ok(send("GET", "/api/bills/unbilled-medicines?patientId=" + p, "bina.billing", null)).body().findValuesAsString("dispensationLineId")).doesNotContain(med);

        // take a line off and finalise: a number, then nothing changes
        bill = ok(send("POST", "/api/bills/" + bill.get("id").asString() + "/lines/" + lines.get(2).get("id").asString() + "/remove", "bina.billing",
            Map.of("version", bill.get("version").asInt()))).body();
        assertThat(bill.get("lines")).hasSize(4);
        assertThat(bill.get("total").asString()).isEqualTo("844.47");
        var fin = ok(send("POST", "/api/bills/" + bill.get("id").asString() + "/finalise", "bina.billing", Map.of("version", bill.get("version").asInt()))).body();
        assertThat(fin.get("status").asString()).isEqualTo("FINAL");
        String n1 = fin.get("number").asString();
        assertThat(n1).matches("[A-Z0-9]{1,4}/\\d{4}/\\d{6}").hasSizeLessThanOrEqualTo(16);
        assertThat(fin.get("payable").asString()).isEqualTo("844.00");
        assertThat(send("POST", "/api/bills/" + fin.get("id").asString() + "/charges", "bina.billing",
            Map.of("chargeItemId", c.get("OPD-CONSULT"), "qty", 1, "version", fin.get("version").asInt())).raw()).contains("bill-not-draft");

        // the next bill gets the next number
        other = add(other, c.get("OPD-FOLLOWUP"), 1, null, "bina.billing");
        String n2 = ok(send("POST", "/api/bills/" + other.get("id").asString() + "/finalise", "bina.billing", Map.of("version", other.get("version").asInt())))
            .body().get("number").asString();
        assertThat(Long.parseLong(n2.substring(n2.lastIndexOf('/') + 1))).isEqualTo(Long.parseLong(n1.substring(n1.lastIndexOf('/') + 1)) + 1);

        // the printed bill: tax summary per rate, the round-off, the payable
        var page = raw("GET", "/api/bills/" + fin.get("id").asString() + "/print", "bina.billing", null);
        assertThat(page.body()).contains("Tax invoice").contains(n1).contains("Round off ₹-0.47").contains("Payable ₹844.00").contains("Bill Patient " + run);

        // cancelling needs BILL_CANCEL; the number stays and the medicine can be billed again
        assertThat(send("POST", "/api/bills/" + fin.get("id").asString() + "/cancel", "bina.billing", Map.of("reason", "x", "version", fin.get("version").asInt())).status())
            .isEqualTo(403);
        var can = ok(send("POST", "/api/bills/" + fin.get("id").asString() + "/cancel", "ajay.admin", Map.of("reason", "Wrong patient", "version", fin.get("version").asInt()))).body();
        assertThat(can.get("status").asString()).isEqualTo("CANCELLED");
        assertThat(can.get("number").asString()).isEqualTo(n1);
        assertThat(ok(send("GET", "/api/bills/unbilled-medicines?patientId=" + p, "bina.billing", null)).body().findValuesAsString("dispensationLineId")).contains(med);
        assertThat(raw("GET", "/api/bills/" + fin.get("id").asString() + "/print", "ajay.admin", null).body()).contains("CANCELLED: Wrong patient");
        assertThat(ok(send("GET", "/api/bills?patientId=" + p, "bina.billing", null)).body()).hasSize(2);
        assertThat(send("GET", "/api/bills?patientId=" + p, "dev.doctor", null).status()).isEqualTo(403);

        // the database keeps lines' money as written
        assertThat(catchThrowable(() -> app.sql("UPDATE bill_line SET amount_paise = 1 WHERE bill_id = ?::uuid").param(fin.get("id").asString()).update())).isNotNull();
    }
}
