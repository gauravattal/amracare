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

/** DEV-042 done-when: EC-39 (advances over several bills), EC-40 (credit note with an approver), EC-42 (cash with a voucher, bank transfer with approval above the limit), EC-43 (cancel a paid bill). */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class AccountsIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired TestClock.Settable clock;
    @Autowired in.amracare.numbering.NumberSeries numbers;
    @Autowired FakePaymentGateway fake;
    final HttpClient http = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    static final String A = TestData.FACILITY_A.toString();
    static JdbcClient app;
    static int phone = 0;
    final String run = UUID.randomUUID().toString().substring(0, 6).toUpperCase(Locale.ROOT);
    LocalDateTime t0 = LocalDateTime.of(2027, 3, 10, 11, 0);

    @BeforeEach void setUp() {
        TestData.ensureSeeded();
        for (var s : Map.of("mrn", "TA1", "mrn-temp", "TT1").entrySet()) {
            try { numbers.configure(TestData.TENANT_A, TestData.FACILITY_A, s.getKey(), s.getValue()); }
            catch (in.amracare.shared.UserError e) { if (!e.code().equals("series-exists")) throw e; }
        }
        clock.setIst(t0);
        if (app == null) app = JdbcClient.create(new SingleConnectionDataSource(DatabaseIT.jdbcUrl(), "amracare_app", "amracare", true));
        app.sql("SELECT set_config('app.tenant_id', ?, false)").param(TestData.TENANT_A.toString()).query(String.class).single();
    }
    @AfterEach void tearDown() { clock.reset(); }

    record Res(int status, JsonNode body, String raw) {}
    HttpResponse<String> raw(String method, String path, String token, Object body, Map<String, String> headers) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "application/json").header("X-Facility-Id", A);
        if (token != null) b.header("Authorization", "Bearer " + token);
        if (!method.equals("GET") && token != null) b.header("Idempotency-Key", "k-" + UUID.randomUUID());
        headers.forEach(b::header);
        String s = body == null ? null : body instanceof String str ? str : json.writeValueAsString(body);
        b.method(method, s == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(s));
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }
    Res send(String method, String path, String token, Object body) throws Exception {
        var r = raw(method, path, token, body, Map.of());
        boolean isJson = r.headers().firstValue("Content-Type").orElse("").contains("json");
        return new Res(r.statusCode(), isJson && !r.body().isBlank() ? json.readTree(r.body()) : null, r.body());
    }
    Res ok(Res r) { assertThat(r.status()).as(r.raw()).isBetween(200, 204); return r; }

    String patient() throws Exception {
        return ok(send("POST", "/api/patients", "rita.reception", Map.of("fullName", "Pay Patient " + run, "sex", "FEMALE", "ageYears", 35,
            "phone", "98060" + String.format("%05d", (System.nanoTime() / 1000 + ++phone) % 100000), "confirmedNew", true))).body().get("id").asString();
    }
    /** A final bill for the patient: consultation ₹300 + 7 copies ₹70 = ₹370. */
    JsonNode finalBill(String p, boolean copies) throws Exception {
        ok(send("POST", "/api/charge-items/starter", "ajay.admin", null));
        Map<String, String> c = new HashMap<>();
        for (var x : ok(send("GET", "/api/charge-items", "bina.billing", null)).body()) c.put(x.get("code").asString(), x.get("id").asString());
        var b = ok(send("POST", "/api/bills", "bina.billing", Map.of("patientId", p))).body();
        b = ok(send("POST", "/api/bills/" + b.get("id").asString() + "/charges", "bina.billing", Map.of("chargeItemId", c.get("OPD-CONSULT"), "qty", 1, "version", b.get("version").asInt()))).body();
        if (copies) b = ok(send("POST", "/api/bills/" + b.get("id").asString() + "/charges", "bina.billing", Map.of("chargeItemId", c.get("OTH-COPY"), "qty", 7, "version", b.get("version").asInt()))).body();
        return ok(send("POST", "/api/bills/" + b.get("id").asString() + "/finalise", "bina.billing", Map.of("version", b.get("version").asInt()))).body();
    }
    JsonNode account(String bill) throws Exception { return ok(send("GET", "/api/bills/" + bill + "/account", "rita.reception", null)).body(); }
    int webhook(String orderId, String paymentId, String amount, boolean goodSignature) throws Exception {
        String body = json.writeValueAsString(Map.of("type", "PAYMENT_SUCCESS_WEBHOOK", "event_time", "2027-03-10T11:05:00+05:30", "data", Map.of(
            "order", Map.of("order_id", orderId, "order_amount", amount, "order_currency", "INR"),
            "payment", Map.of("cf_payment_id", paymentId, "payment_status", "SUCCESS", "payment_amount", amount, "payment_group", "upi"))));
        String ts = "1773120900";
        String sig = goodSignature ? FakePaymentGateway.sign(ts, body, FakePaymentGateway.SECRET) : "bad";
        return raw("POST", "/api/webhooks/payments", null, body, Map.of("x-webhook-timestamp", ts, "x-webhook-signature", sig)).statusCode();
    }
    JsonNode patientAccount(String p) throws Exception { return ok(send("GET", "/api/patients/" + p + "/account", "rita.reception", null)).body(); }
    String id(JsonNode n) { return n.get("id").asString(); }

    @Test void anAdvancePaysSeveralBillsPartlyAndTheRestStaysAsBalance() throws Exception {   // EC-39
        String p = patient();
        var adv = ok(send("POST", "/api/patients/" + p + "/advances/cash", "rita.reception", Map.of("amount", "1000"))).body();
        assertThat(adv.get("billNumber").isNull()).isTrue();
        assertThat(adv.get("unallocated").asString()).isEqualTo("1000.00");
        assertThat(raw("GET", "/api/payments/" + id(adv) + "/receipt", "rita.reception", null, Map.of()).body()).contains("Advance (kept as the patient");
        assertThat(patientAccount(p).get("balance").asString()).isEqualTo("1000.00");
        assertThat(send("POST", "/api/patients/" + p + "/advances/cash", "dev.doctor", Map.of("amount", "1")).status()).isEqualTo(403);

        String b1 = id(finalBill(p, true)), b2 = id(finalBill(p, false));   // ₹370 and ₹300
        var acc = patientAccount(p);
        assertThat(acc.get("openBills").size()).isEqualTo(2);
        assertThat(acc.get("due").asString()).isEqualTo("670.00");
        var settled = ok(send("POST", "/api/patients/" + p + "/settle", "rita.reception", null)).body();
        assertThat(settled.get("used").asString()).isEqualTo("670.00");
        assertThat(settled.get("bills").size()).isZero();
        assertThat(account(b1).get("due").asString()).isEqualTo("0.00");
        assertThat(account(b2).get("paid").asString()).isEqualTo("300.00");
        assertThat(patientAccount(p).get("balance").asString()).isEqualTo("330.00");
        assertThat(send("POST", "/api/patients/" + p + "/settle", "rita.reception", null).raw()).contains("nothing-to-settle");

        // a third bill: part cash, part balance
        String b3 = id(finalBill(p, false));
        ok(send("POST", "/api/bills/" + b3 + "/payments/cash", "rita.reception", Map.of("amount", "100")));
        assertThat(send("POST", "/api/bills/" + b3 + "/payments/balance", "rita.reception", Map.of("amount", "250")).raw()).contains("more-than-due");
        assertThat(send("POST", "/api/bills/" + b3 + "/payments/balance", "rita.reception", Map.of("amount", "331")).raw()).contains("more-than-balance");
        var a3 = ok(send("POST", "/api/bills/" + b3 + "/payments/balance", "rita.reception", Map.of("amount", "150"))).body();
        assertThat(a3.get("due").asString()).isEqualTo("50.00");
        assertThat(a3.get("paid").asString()).isEqualTo("250.00");
        assertThat(a3.get("payments").findValuesAsString("allocated")).contains("100.00", "150.00");
        assertThat(patientAccount(p).get("balance").asString()).isEqualTo("180.00");
        // without an amount: as much as both allow
        assertThat(ok(send("POST", "/api/bills/" + b3 + "/payments/balance", "rita.reception", Map.of())).body().get("due").asString()).isEqualTo("0.00");
        assertThat(patientAccount(p).get("balance").asString()).isEqualTo("130.00");

        // a UPI advance waits; no other advance meanwhile; paid, it adds to the balance
        var upi = ok(send("POST", "/api/patients/" + p + "/advances/upi", "rita.reception", Map.of("amount", "70"))).body();
        assertThat(patientAccount(p).get("pendingUpi").get("id").asString()).isEqualTo(id(upi.get("payment")));
        assertThat(send("POST", "/api/patients/" + p + "/advances/cash", "rita.reception", Map.of("amount", "1")).raw()).contains("upi-pending");
        fake.pay(upi.get("payment").get("gatewayOrderId").asString());
        ok(send("POST", "/api/payments/" + id(upi.get("payment")) + "/check", "rita.reception", null));
        assertThat(patientAccount(p).get("balance").asString()).isEqualTo("200.00");
    }

    @Test void desksSpendingTheSameBalanceAtOnceNeverSpendItTwice() throws Exception {   // EC-39 under load
        String p = patient();
        ok(send("POST", "/api/patients/" + p + "/advances/cash", "rita.reception", Map.of("amount", "300")));
        List<String> bills = new ArrayList<>();
        for (int i = 0; i < 4; i++) bills.add(id(finalBill(p, false)));
        var pool = java.util.concurrent.Executors.newFixedThreadPool(4);
        List<java.util.concurrent.Future<Res>> results = new ArrayList<>();
        for (String b : bills) results.add(pool.submit(() -> send("POST", "/api/bills/" + b + "/payments/balance", "rita.reception", Map.of())));
        int okCount = 0;
        for (var f : results) if (f.get().status() == 200) okCount++;
        pool.shutdown();
        assertThat(okCount).isEqualTo(1);
        long paid = 0;
        for (String b : bills) paid += Math.round(Double.parseDouble(account(b).get("paid").asString()) * 100);
        assertThat(paid).isEqualTo(30000);
        assertThat(patientAccount(p).get("balance").asString()).isEqualTo("0.00");
    }

    @Test void aDiscountAfterPostingIsACreditNoteSomeoneElseApproves() throws Exception {   // EC-40
        String p = patient();
        var bill = finalBill(p, true);   // ₹370
        String b = id(bill);
        ok(send("POST", "/api/bills/" + b + "/payments/cash", "rita.reception", Map.of("amount", "370")));
        assertThat(send("POST", "/api/bills/" + b + "/credit-notes", "bina.billing", Map.of("amount", "371", "reason", "Too much")).raw()).contains("credit-too-big");
        var cn = ok(send("POST", "/api/bills/" + b + "/credit-notes", "bina.billing", Map.of("amount", "37", "reason", "Senior citizen discount"))).body();
        assertThat(cn.get("status").asString()).isEqualTo("REQUESTED");
        assertThat(cn.get("number").isNull()).isTrue();
        assertThat(cn.get("canDecide").asBoolean()).isFalse();
        assertThat(send("POST", "/api/bill-credit-notes/" + id(cn) + "/approve", "bina.billing", Map.of()).raw()).contains("approver-same-person");
        assertThat(send("POST", "/api/bill-credit-notes/" + id(cn) + "/approve", "rita.reception", Map.of()).status()).isEqualTo(403);
        assertThat(ok(send("GET", "/api/bill-credit-notes", "omkar.owner", null)).body().findValuesAsString("id")).contains(id(cn));
        assertThat(account(b).get("due").asString()).isEqualTo("0.00");   // nothing changes until approved
        var ap = ok(send("POST", "/api/bill-credit-notes/" + id(cn) + "/approve", "omkar.owner", Map.of("note", "OK"))).body();
        assertThat(ap.get("status").asString()).isEqualTo("APPROVED");
        assertThat(ap.get("number").asString()).matches("[A-Z0-9]{1,4}/\\d{4}/\\d{6}");
        assertThat(ap.get("decidedName").asString()).isNotBlank();
        var acc = account(b);
        assertThat(acc.get("payable").asString()).isEqualTo("370.00");   // the bill is unchanged
        assertThat(acc.get("credited").asString()).isEqualTo("37.00");
        assertThat(acc.get("net").asString()).isEqualTo("333.00");
        assertThat(acc.get("paid").asString()).isEqualTo("333.00");
        assertThat(acc.get("toRefund").asString()).isEqualTo("37.00");   // paid beyond the new net, now the patient's balance
        assertThat(ok(send("GET", "/api/bills/" + b, "bina.billing", null)).body().get("payable").asString()).isEqualTo("370.00");
        String print = raw("GET", "/api/bill-credit-notes/" + id(cn) + "/print", "bina.billing", null, Map.of()).body();
        assertThat(print).contains("Credit note " + ap.get("number").asString()).contains("Senior citizen discount").contains("18%").contains("Credit ₹37.00");
        assertThat(raw("GET", "/api/bills/" + b + "/print", "bina.billing", null, Map.of()).body()).contains("Credit note " + ap.get("number").asString());
        // a second one, rejected
        var cn2 = ok(send("POST", "/api/bills/" + b + "/credit-notes", "bina.billing", Map.of("amount", "10", "reason", "Again"))).body();
        assertThat(ok(send("POST", "/api/bill-credit-notes/" + id(cn2) + "/reject", "omkar.owner", Map.of("note", "No"))).body().get("status").asString()).isEqualTo("REJECTED");
        assertThat(send("POST", "/api/bill-credit-notes/" + id(cn2) + "/approve", "omkar.owner", Map.of()).raw()).contains("credit-note-decided");
        assertThat(account(b).get("net").asString()).isEqualTo("333.00");
        // the database keeps an approved credit note as it is
        assertThat(org.assertj.core.api.Assertions.catchThrowable(() ->
            app.sql("UPDATE bill_credit_note SET amount_paise = 1 WHERE id = ?::uuid").param(id(cn)).update())).isNotNull();
    }

    @Test void aPaidBillIsCancelledOnlyByACreditNoteAndTheMoneyIsRefunded() throws Exception {   // EC-43, EC-42
        String p = patient();
        var bill = finalBill(p, false);   // ₹300
        String b = id(bill), number = bill.get("number").asString();
        ok(send("POST", "/api/bills/" + b + "/payments/cash", "rita.reception", Map.of("amount", "300")));
        var waiting = ok(send("POST", "/api/bills/" + b + "/credit-notes", "bina.billing", Map.of("amount", "30", "reason", "Discount"))).body();
        var latest = ok(send("GET", "/api/bills/" + b, "ajay.admin", null)).body();
        var can = ok(send("POST", "/api/bills/" + b + "/cancel", "ajay.admin", Map.of("reason", "Wrong patient", "version", latest.get("version").asInt()))).body();
        assertThat(can.get("status").asString()).isEqualTo("CANCELLED");
        assertThat(can.get("number").asString()).isEqualTo(number);   // the number stays used
        var acc = account(b);
        assertThat(acc.get("paid").asString()).isEqualTo("0.00");
        assertThat(acc.get("toRefund").asString()).isEqualTo("300.00");
        var notes = acc.get("creditNotes");
        assertThat(notes.findValuesAsString("kind")).containsExactlyInAnyOrder("DISCOUNT", "CANCEL");
        for (var n : notes) {
            if (n.get("kind").asString().equals("CANCEL")) { assertThat(n.get("status").asString()).isEqualTo("APPROVED"); assertThat(n.get("amount").asString()).isEqualTo("300.00"); }
            else assertThat(n.get("status").asString()).isEqualTo("REJECTED");
        }
        assertThat(send("POST", "/api/bill-credit-notes/" + id(waiting) + "/approve", "omkar.owner", Map.of()).raw()).contains("credit-note-decided");
        assertThat(raw("GET", "/api/bills/" + b + "/print", "ajay.admin", null, Map.of()).body()).contains("CANCELLED").contains("Credit note ");

        // EC-42: cash, with a voucher to sign
        assertThat(send("POST", "/api/patients/" + p + "/refunds", "rita.reception", Map.of("amount", "300", "reason", "Cancelled")).status()).isEqualTo(403);
        var r = ok(send("POST", "/api/patients/" + p + "/refunds", "ajay.admin", Map.of("amount", "300", "reason", "Bill cancelled", "billId", b))).body();
        assertThat(r.get("method").asString()).isEqualTo("CASH");
        assertThat(r.get("billNumber").asString()).isEqualTo(number);
        String v = raw("GET", "/api/refunds/" + id(r) + "/voucher", "ajay.admin", null, Map.of()).body();
        assertThat(v).contains("Refund voucher " + r.get("number").asString()).contains("Paid back ₹300.00").contains("signature").contains(number);
        assertThat(patientAccount(p).get("balance").asString()).isEqualTo("0.00");
        assertThat(send("POST", "/api/patients/" + p + "/refunds", "ajay.admin", Map.of("amount", "1", "reason", "x")).raw()).contains("refund-too-big");
    }

    @Test void aboveTheCashLimitRefundsGoByBankTransferWithApproval() throws Exception {   // EC-42
        assertThat(ok(send("GET", "/api/billing/settings", "ajay.admin", null)).body().get("cashRefundLimit").asString()).isNotBlank();
        assertThat(send("PUT", "/api/billing/settings", "rita.reception", Map.of("cashRefundLimit", "100")).status()).isEqualTo(403);
        String old = ok(send("GET", "/api/billing/settings", "ajay.admin", null)).body().get("cashRefundLimit").asString();
        try {
            assertThat(ok(send("PUT", "/api/billing/settings", "ajay.admin", Map.of("cashRefundLimit", "100"))).body().get("cashRefundLimit").asString()).isEqualTo("100.00");
            String p = patient();
            ok(send("POST", "/api/patients/" + p + "/advances/cash", "rita.reception", Map.of("amount", "1000")));
            assertThat(send("POST", "/api/patients/" + p + "/refunds", "ajay.admin", Map.of("amount", "500", "reason", "Not admitted")).raw()).contains("refund-needs-transfer");
            ok(send("POST", "/api/patients/" + p + "/refunds", "ajay.admin", Map.of("amount", "100", "reason", "Part back")));   // at the limit: cash
            var bad = Map.of("amount", "500", "reason", "Not admitted", "accountName", "Asha Patil", "accountNumber", "12345", "ifsc", "SBIN0001234");
            assertThat(send("POST", "/api/patients/" + p + "/refund-requests", "ajay.admin", bad).status()).isEqualTo(400);
            var req = ok(send("POST", "/api/patients/" + p + "/refund-requests", "ajay.admin",
                Map.of("amount", "500", "reason", "Not admitted", "accountName", "Asha Patil", "accountNumber", "123456789012", "ifsc", "SBIN0001234"))).body();
            assertThat(req.get("status").asString()).isEqualTo("REQUESTED");
            assertThat(patientAccount(p).get("balance").asString()).isEqualTo("400.00");   // held for the request
            assertThat(send("POST", "/api/refund-requests/" + id(req) + "/transferred", "ajay.admin", Map.of("bankReference", "UTR12345678")).raw()).contains("refund-not-approved");
            assertThat(send("POST", "/api/refund-requests/" + id(req) + "/approve", "ajay.admin", Map.of()).raw()).contains("approver-same-person");
            assertThat(ok(send("GET", "/api/refund-requests", "omkar.owner", null)).body().findValuesAsString("id")).contains(id(req));
            assertThat(ok(send("POST", "/api/refund-requests/" + id(req) + "/approve", "omkar.owner", Map.of("note", "OK"))).body().get("status").asString()).isEqualTo("APPROVED");
            var paid = ok(send("POST", "/api/refund-requests/" + id(req) + "/transferred", "ajay.admin", Map.of("bankReference", "UTR12345678"))).body();
            assertThat(paid.get("status").asString()).isEqualTo("PAID");
            assertThat(paid.get("refundNumber").asString()).matches("[A-Z0-9]{1,4}/\\d{4}/\\d{6}");
            assertThat(paid.get("bankReference").asString()).isEqualTo("UTR12345678");
            var acc = patientAccount(p);
            assertThat(acc.get("balance").asString()).isEqualTo("400.00");
            assertThat(acc.get("refunds").findValuesAsString("method")).contains("BANK_TRANSFER", "CASH");
            // a second request, rejected: the money is back in the balance
            var req2 = ok(send("POST", "/api/patients/" + p + "/refund-requests", "ajay.admin",
                Map.of("amount", "400", "reason", "Rest", "accountName", "Asha Patil", "accountNumber", "123456789012", "ifsc", "SBIN0001234"))).body();
            assertThat(patientAccount(p).get("balance").asString()).isEqualTo("0.00");
            assertThat(send("POST", "/api/patients/" + p + "/refund-requests", "ajay.admin",
                Map.of("amount", "1", "reason", "x", "accountName", "A", "accountNumber", "123456789012", "ifsc", "SBIN0001234")).raw()).contains("refund-too-big");
            assertThat(ok(send("POST", "/api/refund-requests/" + id(req2) + "/reject", "omkar.owner", Map.of("note", "Use for the next visit"))).body()
                .get("status").asString()).isEqualTo("REJECTED");
            assertThat(patientAccount(p).get("balance").asString()).isEqualTo("400.00");
        } finally {
            ok(send("PUT", "/api/billing/settings", "ajay.admin", Map.of("cashRefundLimit", old)));
        }
    }
}
