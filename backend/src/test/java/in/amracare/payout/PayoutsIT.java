package in.amracare.payout;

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

/** DEV-075 done-when: EC-54 passes (handbook 9az). A doctor's bill is paid in two parts, the month is closed, then the bill is
 *  cancelled and refunded: negative payout lines go in the next month and the closed month never changes. */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class PayoutsIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired TestClock.Settable clock;
    @Autowired in.amracare.numbering.NumberSeries numbers;
    final HttpClient http = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    static final String A = TestData.FACILITY_A.toString();
    static JdbcClient app;
    final String run = UUID.randomUUID().toString().substring(0, 6).toUpperCase(Locale.ROOT);

    @BeforeEach void setUp() {
        TestData.ensureSeeded();
        for (var s : Map.of("mrn", "TA1", "mrn-temp", "TT1").entrySet()) {
            try { numbers.configure(TestData.TENANT_A, TestData.FACILITY_A, s.getKey(), s.getValue()); }
            catch (in.amracare.shared.UserError e) { if (!e.code().equals("series-exists")) throw e; }
        }
        if (app == null) {
            app = JdbcClient.create(new SingleConnectionDataSource(DatabaseIT.jdbcUrl(), "amracare_app", "amracare", true));
            app.sql("SELECT set_config('app.tenant_id', ?, false)").param(TestData.TENANT_A.toString()).query(String.class).single();
        }
    }
    @AfterEach void tearDown() { clock.reset(); }

    record Res(int status, JsonNode body, String raw) {}
    Res send(String method, String path, String token, Object body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "application/json").header("X-Facility-Id", A)
            .header("Authorization", "Bearer " + token);
        if (!method.equals("GET")) b.header("Idempotency-Key", "k-" + UUID.randomUUID());
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        var r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        boolean isJson = r.headers().firstValue("Content-Type").orElse("").contains("json");
        return new Res(r.statusCode(), isJson && !r.body().isBlank() ? json.readTree(r.body()) : null, r.body());
    }
    Res ok(Res r) { assertThat(r.status()).as(r.raw()).isBetween(200, 204); return r; }
    static String id(JsonNode n) { return n.get("id").asString(); }

    Map<String, String> charges() throws Exception {
        ok(send("POST", "/api/charge-items/starter", "ajay.admin", null));
        Map<String, String> c = new HashMap<>();
        for (var x : ok(send("GET", "/api/charge-items", "bina.billing", null)).body()) c.put(x.get("code").asString(), x.get("id").asString());
        return c;
    }
    String doctor(String name) throws Exception { return id(ok(send("POST", "/api/doctors", "ajay.admin", Map.of("fullName", name + " " + run, "specialty", "Medicine"))).body()); }
    String patient() throws Exception {
        return ok(send("POST", "/api/patients", "rita.reception", Map.of("fullName", "Payout Patient " + run, "sex", "MALE", "ageYears", 50,
            "phone", "98070" + String.format("%05d", (System.nanoTime() / 1000) % 100000), "confirmedNew", true))).body().get("id").asString();
    }
    JsonNode addLine(JsonNode bill, String charge, int qty, String doctor) throws Exception {
        Map<String, Object> m = new HashMap<>(Map.of("chargeItemId", charge, "qty", qty, "version", bill.get("version").asInt()));
        if (doctor != null) m.put("doctorId", doctor);
        return ok(send("POST", "/api/bills/" + id(bill) + "/charges", "bina.billing", m)).body();
    }
    JsonNode month(String m) throws Exception { return ok(send("GET", "/api/payouts/months/" + m, "omkar.owner", null)).body(); }
    List<String> amounts(JsonNode month, String doctorName) {
        List<String> out = new ArrayList<>();
        for (var l : month.get("lines")) if (l.get("doctorName").asString().equals(doctorName)) out.add(l.get("description").asString() + " " + l.get("amount").asString());
        return out;
    }
    JsonNode doctorTotal(JsonNode month, String doctorName) {
        for (var d : month.get("doctors")) if (d.get("doctorName").asString().equals(doctorName)) return d;
        return null;
    }

    @Test void ec54ARefundAfterTheMonthClosedIsANegativeLineInTheNextMonth() throws Exception {
        clock.setIst(LocalDateTime.of(2027, 11, 2, 10, 0));
        var c = charges();
        String dr = doctor("Dr Sneha Kale"), name = "Dr Sneha Kale " + run;
        // rules: 60% of her consultations; ₹100 for each ECG she does
        assertThat(send("POST", "/api/payout-rules", "bina.billing", Map.of("doctorId", dr, "chargeKind", "CONSULTATION", "method", "PERCENT", "percent", "60",
            "effectiveFrom", "2027-11-02")).status()).isEqualTo(403);
        assertThat(send("POST", "/api/payout-rules", "ajay.admin", Map.of("doctorId", dr, "chargeKind", "CONSULTATION", "method", "PERCENT", "percent", "60",
            "effectiveFrom", "2027-11-01")).raw()).contains("rule-in-past");
        assertThat(send("POST", "/api/payout-rules", "ajay.admin", Map.of("doctorId", dr, "chargeKind", "CONSULTATION", "method", "PERCENT",
            "effectiveFrom", "2027-11-02")).raw()).contains("percent-needed");
        ok(send("POST", "/api/payout-rules", "ajay.admin", Map.of("doctorId", dr, "chargeKind", "CONSULTATION", "method", "PERCENT", "percent", "60",
            "effectiveFrom", "2027-11-02", "note", "Visiting physician")));
        var rules = ok(send("POST", "/api/payout-rules", "ajay.admin", Map.of("doctorId", dr, "chargeItemId", c.get("PROC-ECG"), "method", "FIXED", "amount", "100",
            "effectiveFrom", "2027-11-02"))).body();
        assertThat(send("POST", "/api/payout-rules", "ajay.admin", Map.of("doctorId", dr, "chargeItemId", c.get("PROC-ECG"), "method", "FIXED", "amount", "120",
            "effectiveFrom", "2027-11-02")).raw()).contains("rule-exists");
        int mine = 0;
        for (var r : rules) if (dr.equals(r.path("doctorId").asString(""))) { mine++; assertThat(r.get("current").asBoolean()).isTrue(); }
        assertThat(mine).isEqualTo(2);

        // a bill: her consultation ₹300, two ECGs ₹500 by her, a blood sugar ₹80 nobody earns
        var bill = ok(send("POST", "/api/bills", "bina.billing", Map.of("patientId", patient()))).body();
        bill = addLine(bill, c.get("OPD-CONSULT"), 1, dr);
        bill = addLine(bill, c.get("PROC-ECG"), 2, dr);
        bill = addLine(bill, c.get("LAB-RBS"), 1, null);
        assertThat(bill.get("lines").get(0).get("doctorId").asString()).isEqualTo(dr);
        bill = ok(send("POST", "/api/bills/" + id(bill) + "/finalise", "bina.billing", Map.of("version", bill.get("version").asInt()))).body();
        String b = id(bill);
        assertThat(bill.get("payable").asString()).isEqualTo("880.00");
        assertThat(amounts(month("2027-11"), name)).isEmpty();                   // raised is not earned

        // paid in two parts: each pays out its share (half, then the rest)
        clock.setIst(LocalDateTime.of(2027, 11, 10, 10, 0));
        ok(send("POST", "/api/bills/" + b + "/payments/cash", "rita.reception", Map.of("amount", "440")));
        assertThat(amounts(month("2027-11"), name)).containsExactly("OPD consultation 90.00", "ECG 100.00");
        // a new rule later does not change a bill already finalised
        clock.setIst(LocalDateTime.of(2027, 11, 25, 10, 0));
        ok(send("POST", "/api/payout-rules", "ajay.admin", Map.of("doctorId", dr, "chargeKind", "CONSULTATION", "method", "PERCENT", "percent", "50",
            "effectiveFrom", "2027-11-26")));
        clock.setIst(LocalDateTime.of(2027, 11, 28, 10, 0));
        ok(send("POST", "/api/bills/" + b + "/payments/cash", "rita.reception", Map.of("amount", "440")));
        var nov = month("2027-11");
        assertThat(amounts(nov, name)).containsExactly("OPD consultation 90.00", "ECG 100.00", "OPD consultation 90.00", "ECG 100.00");
        assertThat(doctorTotal(nov, name).get("net").asString()).isEqualTo("380.00");
        assertThat(nov.get("canClose").asBoolean()).isFalse();                   // November is not over yet

        // December: the owner closes November, at the total he saw
        clock.setIst(LocalDateTime.of(2027, 12, 3, 10, 0));
        nov = month("2027-11");
        String total = nov.get("total").asString();
        assertThat(nov.get("canClose").asBoolean()).isTrue();
        assertThat(send("POST", "/api/payouts/months/2027-11/close", "ajay.admin", Map.of("total", total)).status()).isEqualTo(403);
        assertThat(send("POST", "/api/payouts/months/2027-11/close", "omkar.owner", Map.of("total", "1.00")).raw()).contains("payout-changed");
        assertThat(send("POST", "/api/payouts/months/2027-12/close", "omkar.owner", Map.of("total", "0.00")).raw()).contains("month-not-over");
        nov = ok(send("POST", "/api/payouts/months/2027-11/close", "omkar.owner", Map.of("total", total))).body();
        assertThat(nov.get("closed").asBoolean()).isTrue();
        assertThat(send("POST", "/api/payouts/months/2027-11/close", "omkar.owner", Map.of("total", total)).raw()).contains("month-closed");

        // EC-54: the bill is cancelled and refunded after November closed
        clock.setIst(LocalDateTime.of(2027, 12, 5, 10, 0));
        var latest = ok(send("GET", "/api/bills/" + b, "ajay.admin", null)).body();
        ok(send("POST", "/api/bills/" + b + "/cancel", "ajay.admin", Map.of("reason", "Charged to the wrong patient", "version", latest.get("version").asInt())));
        ok(send("POST", "/api/patients/" + bill.get("patientId").asString() + "/refunds", "ajay.admin", Map.of("amount", "880", "reason", "Bill cancelled", "billId", b)));
        var dec = month("2027-12");
        // the money went back one payment at a time, so the payout went back in the same steps
        assertThat(amounts(dec, name)).containsExactlyInAnyOrder("OPD consultation -90.00", "ECG -100.00", "OPD consultation -90.00", "ECG -100.00");
        assertThat(doctorTotal(dec, name).get("reversed").asString()).isEqualTo("380.00");
        assertThat(doctorTotal(dec, name).get("net").asString()).isEqualTo("-380.00");
        nov = month("2027-11");
        assertThat(nov.get("total").asString()).isEqualTo(total);                // the closed month did not change
        assertThat(amounts(nov, name)).hasSize(4);
        for (var m : ok(send("GET", "/api/payouts/months", "omkar.owner", null)).body())
            if (m.get("month").asString().equals("2027-11")) { assertThat(m.get("closed").asBoolean()).isTrue(); assertThat(m.get("total").asString()).isEqualTo(total); }

        // nothing can be written into a closed month, and nothing is changed or deleted
        assertThat(catchThrowable(() -> app.sql("""
                INSERT INTO payout_line (id, tenant_id, facility_id, doctor_id, bill_id, basis_id, month, amount_paise, received_paise, payable_paise, created_at)
                SELECT gen_random_uuid(), tenant_id, facility_id, doctor_id, bill_id, basis_id, DATE '2027-11-01', 1, 0, 0, now() FROM payout_line LIMIT 1""").update()))
            .hasMessageContaining("closed");
        assertThat(catchThrowable(() -> app.sql("UPDATE payout_line SET amount_paise = 1").update())).isNotNull();
        assertThat(catchThrowable(() -> app.sql("DELETE FROM payout_basis").update())).isNotNull();
        assertThat(catchThrowable(() -> app.sql("DELETE FROM payout_month").update())).isNotNull();
        assertThat(send("GET", "/api/payouts/months/2027-12", "nina.nurse", null).status()).isEqualTo(403);
        assertThat(send("GET", "/api/payout-rules", "bina.billing", null).status()).isEqualTo(403);
    }

    @Test void aVisitFeeIsPaidOnceAndADiscountAfterPaymentGivesBackItsShare() throws Exception {
        clock.setIst(LocalDateTime.of(2027, 9, 6, 10, 0));
        var c = charges();
        String dr = doctor("Dr Anil Bhonde"), name = "Dr Anil Bhonde " + run;
        ok(send("POST", "/api/payout-rules", "ajay.admin", Map.of("doctorId", dr, "method", "PER_VISIT", "amount", "250", "effectiveFrom", "2027-09-06")));
        var bill = ok(send("POST", "/api/bills", "bina.billing", Map.of("patientId", patient()))).body();
        bill = addLine(bill, c.get("OPD-CONSULT"), 1, dr);
        bill = addLine(bill, c.get("PROC-DRESSING"), 1, dr);
        bill = ok(send("POST", "/api/bills/" + id(bill) + "/finalise", "bina.billing", Map.of("version", bill.get("version").asInt()))).body();
        String b = id(bill);   // ₹450
        ok(send("POST", "/api/bills/" + b + "/payments/cash", "rita.reception", Map.of("amount", "450")));
        assertThat(amounts(month("2027-09"), name)).containsExactly("OPD consultation 250.00");   // once for the visit
        // a ₹90 discount after payment: a fifth of the money goes back to the patient, and a fifth of the fee
        var cn = ok(send("POST", "/api/bills/" + b + "/credit-notes", "bina.billing", Map.of("amount", "90", "reason", "Staff family"))).body();
        ok(send("POST", "/api/bill-credit-notes/" + id(cn) + "/approve", "omkar.owner", Map.of("note", "OK")));
        assertThat(amounts(month("2027-09"), name)).containsExactly("OPD consultation 250.00", "OPD consultation -50.00");
    }

    /** DEV-076 done-when: the statements match a hand calculation (threshold ₹200 for the test; 10%, 20% without a PAN). */
    @Test void dev076StatementsWithTdsMatchAHandCalculation() throws Exception {
        clock.setIst(LocalDateTime.of(2028, 1, 5, 10, 0));
        var c = charges();
        String a = doctor("Dr Asha Wagh"), b = doctor("Dr Bhushan Rane"), e = doctor("Dr Chitra Deo");
        assertThat(send("PUT", "/api/payout-doctors/" + a, "ajay.admin", Map.of("engagement", "VISITING", "pan", "abcde1234f", "version", 0)).status()).isEqualTo(400);
        ok(send("PUT", "/api/payout-doctors/" + a, "ajay.admin", Map.of("engagement", "VISITING", "pan", "ABCDE1234F", "version", 0)));
        assertThat(send("PUT", "/api/payout-doctors/" + a, "ajay.admin", Map.of("engagement", "VISITING", "pan", "ABCDE1234F", "version", 0)).raw()).contains("doctor-changed");
        ok(send("PUT", "/api/payout-doctors/" + b, "ajay.admin", Map.of("engagement", "VISITING", "version", 0)));   // no PAN
        var docs = ok(send("PUT", "/api/payout-doctors/" + e, "ajay.admin", Map.of("engagement", "EMPLOYEE", "version", 0))).body();
        assertThat(docs.findValuesAsString("doctorId")).contains(a, b, e);
        var before = ok(send("GET", "/api/payout-settings", "ajay.admin", null)).body();
        assertThat(send("PUT", "/api/payout-settings", "ajay.admin", Map.of("tdsRate", "20", "noPanRate", "10", "threshold", "200", "version", before.get("version").asInt()))
            .raw()).contains("no-pan-rate-lower");
        var set = ok(send("PUT", "/api/payout-settings", "ajay.admin", Map.of("tdsRate", "10", "noPanRate", "20", "threshold", "200", "version", before.get("version").asInt()))).body();
        try {
            for (String d : List.of(a, b, e))
                ok(send("POST", "/api/payout-rules", "ajay.admin", Map.of("doctorId", d, "chargeKind", "CONSULTATION", "method", "PERCENT", "percent", "50", "effectiveFrom", "2028-01-05")));
            // January: one ₹300 consultation each, paid: ₹150 each
            Map<String, String> janBill = new HashMap<>();
            for (String d : List.of(a, b, e)) janBill.put(d, paidBill(c.get("OPD-CONSULT"), 1, d, "300"));
            clock.setIst(LocalDateTime.of(2028, 2, 2, 10, 0));
            assertThat(ok(send("GET", "/api/payouts/months/2028-01/statements", "omkar.owner", null)).body()).isEmpty();   // open: no statements
            ok(send("POST", "/api/payouts/months/2028-01/close", "omkar.owner", Map.of("total", month("2028-01").get("total").asString())));
            var jan = statements("2028-01");
            // the year at ₹150, not over ₹200: no TDS
            assertThat(jan.get(a)).containsEntry("earned", "150.00").containsEntry("yearEarned", "150.00").containsEntry("tds", "0.00").containsEntry("payable", "150.00");
            assertThat(jan.get(b)).containsEntry("tds", "0.00").containsEntry("payable", "150.00");
            assertThat(jan.get(e)).containsEntry("engagement", "EMPLOYEE").containsEntry("tdsRate", "0.00").containsEntry("payable", "150.00");

            // February: Dr Wagh two consultations (₹300 earned), Dr Rane one (₹150); Dr Deo's January bill is cancelled (-₹150)
            clock.setIst(LocalDateTime.of(2028, 2, 10, 10, 0));
            paidBill(c.get("OPD-CONSULT"), 2, a, "600");
            paidBill(c.get("OPD-CONSULT"), 1, b, "300");
            var latest = ok(send("GET", "/api/bills/" + janBill.get(e), "ajay.admin", null)).body();
            ok(send("POST", "/api/bills/" + janBill.get(e) + "/cancel", "ajay.admin", Map.of("reason", "Wrong patient", "version", latest.get("version").asInt())));
            clock.setIst(LocalDateTime.of(2028, 3, 2, 10, 0));
            ok(send("POST", "/api/payouts/months/2028-02/close", "omkar.owner", Map.of("total", month("2028-02").get("total").asString())));
            var feb = statements("2028-02");
            // Dr Wagh: the year ₹450 > ₹200, 10% = ₹45 (January's share deducted now); ₹300 - ₹45 = ₹255
            assertThat(feb.get(a)).containsEntry("earned", "300.00").containsEntry("yearEarned", "450.00").containsEntry("tdsRate", "10.00")
                .containsEntry("tds", "45.00").containsEntry("yearTds", "45.00").containsEntry("payable", "255.00").containsEntry("taxYear", "2027-28");
            // Dr Rane, no PAN: the year ₹300, 20% = ₹60; ₹150 - ₹60 = ₹90
            assertThat(feb.get(b)).containsEntry("yearEarned", "300.00").containsEntry("tdsRate", "20.00").containsEntry("tds", "60.00").containsEntry("payable", "90.00");
            // Dr Deo, salaried: -₹150, nothing payable, -₹150 carried
            assertThat(feb.get(e)).containsEntry("earned", "-150.00").containsEntry("payable", "0.00").containsEntry("carriedOut", "-150.00").containsEntry("tds", "0.00");

            var raw = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/payout-statements/" + feb.get(a).get("id") + "/print"))
                .header("Authorization", "Bearer omkar.owner").header("X-Facility-Id", A).build(), HttpResponse.BodyHandlers.ofString()).body();
            assertThat(raw).contains("Payout statement for February 2028").contains("PAN ABCDE1234F").contains("s. 393(1)").contains("₹-45.00")
                .contains("Tax year 2027-28 to date: fees ₹450.00").contains("<td>Payable</td><td class=\"r\">₹255.00</td>");
            String deo = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/payout-statements/" + feb.get(e).get("id") + "/print"))
                .header("Authorization", "Bearer omkar.owner").header("X-Facility-Id", A).build(), HttpResponse.BodyHandlers.ofString()).body();
            assertThat(deo).contains("Salaried: paid through payroll").contains("Carried to the next statement").doesNotContain("393(1)");
            assertThat(send("GET", "/api/payouts/months/2028-02/statements", "nina.nurse", null).status()).isEqualTo(403);
            assertThat(catchThrowable(() -> app.sql("UPDATE payout_statement SET tds_paise = 0").update())).isNotNull();
            assertThat(catchThrowable(() -> app.sql("DELETE FROM payout_statement").update())).isNotNull();
        } finally {
            ok(send("PUT", "/api/payout-settings", "ajay.admin", Map.of("tdsRate", "10", "noPanRate", "20", "threshold", "50000", "version", set.get("version").asInt())));
        }
    }

    String paidBill(String charge, int qty, String doctor, String pay) throws Exception {
        var bill = ok(send("POST", "/api/bills", "bina.billing", Map.of("patientId", patient()))).body();
        bill = addLine(bill, charge, qty, doctor);
        bill = ok(send("POST", "/api/bills/" + id(bill) + "/finalise", "bina.billing", Map.of("version", bill.get("version").asInt()))).body();
        ok(send("POST", "/api/bills/" + id(bill) + "/payments/cash", "rita.reception", Map.of("amount", pay)));
        return id(bill);
    }

    Map<String, Map<String, String>> statements(String month) throws Exception {
        Map<String, Map<String, String>> out = new HashMap<>();
        for (var s : ok(send("GET", "/api/payouts/months/" + month + "/statements", "omkar.owner", null)).body()) {
            Map<String, String> m = new HashMap<>();
            for (String f : List.of("id", "earned", "yearEarned", "tds", "yearTds", "tdsRate", "payable", "carriedOut", "engagement", "taxYear"))
                m.put(f, s.get(f).asString());
            out.put(s.get("doctorId").asString(), m);
        }
        return out;
    }
}
