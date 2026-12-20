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

/** DEV-041 done-when: EC-37 (webhook twice, late or never) and EC-38 (paid at the bank, app timed out), with the pretend gateway. */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class PaymentsIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired TestClock.Settable clock;
    @Autowired in.amracare.numbering.NumberSeries numbers;
    @Autowired FakePaymentGateway fake;
    @Autowired PaymentStatusJob job;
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
    long receipts(String bill) {
        return app.sql("SELECT count(*) FROM payment WHERE bill_id = ?::uuid AND number IS NOT NULL").param(bill).query(Long.class).single();
    }

    @Test void cashCardAndUpiWithWebhooksTwiceLateOrNever() throws Exception {
        String p = patient();
        var bill = finalBill(p, true);
        String b = bill.get("id").asString();
        assertThat(account(b).get("due").asString()).isEqualTo("370.00");

        // cash and card
        var cash = ok(send("POST", "/api/bills/" + b + "/payments/cash", "rita.reception", Map.of("amount", "100"))).body();
        assertThat(cash.get("status").asString()).isEqualTo("PAID");
        assertThat(cash.get("number").asString()).matches("[A-Z0-9]{1,4}/\\d{4}/\\d{6}");
        assertThat(send("POST", "/api/bills/" + b + "/payments/cash", "rita.reception", Map.of("amount", "300")).raw()).contains("more-than-due");
        assertThat(send("POST", "/api/bills/" + b + "/payments/card", "rita.reception", Map.of("amount", "50")).raw()).contains("card-reference-needed");
        ok(send("POST", "/api/bills/" + b + "/payments/card", "rita.reception", Map.of("amount", "50", "cardReference", "AP123456")));
        assertThat(account(b).get("due").asString()).isEqualTo("220.00");
        assertThat(send("POST", "/api/bills/" + b + "/payments/cash", "dev.doctor", Map.of("amount", "1")).status()).isEqualTo(403);

        // UPI waits: the counter sees it and nothing else can be collected (EC-37: never double-charged)
        var upi = ok(send("POST", "/api/bills/" + b + "/payments/upi", "rita.reception", Map.of("amount", "120"))).body();
        String pay1 = upi.get("payment").get("id").asString(), order1 = upi.get("payment").get("gatewayOrderId").asString();
        assertThat(upi.get("payment").get("status").asString()).isEqualTo("PENDING");
        assertThat(upi.get("payment").get("number").isNull()).isTrue();
        assertThat(upi.get("upiLink").asString()).startsWith("upi://pay");
        assertThat(account(b).get("pendingUpi").get("id").asString()).isEqualTo(pay1);
        assertThat(send("POST", "/api/bills/" + b + "/payments/cash", "rita.reception", Map.of("amount", "10")).raw()).contains("upi-pending");
        assertThat(send("POST", "/api/bills/" + b + "/payments/upi", "rita.reception", Map.of("amount", "10")).raw()).contains("upi-pending");

        // EC-38: the patient paid but the screen timed out: "Check" asks the gateway and makes the receipt
        assertThat(ok(send("POST", "/api/payments/" + pay1 + "/check", "rita.reception", null)).body().get("status").asString()).isEqualTo("PENDING");
        String gp1 = fake.pay(order1);
        var checked = ok(send("POST", "/api/payments/" + pay1 + "/check", "rita.reception", null)).body();
        assertThat(checked.get("status").asString()).isEqualTo("PAID");
        String receipt1 = checked.get("number").asString();
        // EC-37: the webhook then arrives, twice, and changes nothing; a forged one is refused
        assertThat(webhook(order1, gp1, "120.00", false)).isEqualTo(401);
        assertThat(webhook(order1, gp1, "120.00", true)).isEqualTo(200);
        assertThat(webhook(order1, gp1, "120.00", true)).isEqualTo(200);
        assertThat(ok(send("GET", "/api/bills/" + b + "/account", "rita.reception", null)).body().get("payments").get(2).get("number").asString()).isEqualTo(receipt1);
        assertThat(receipts(b)).isEqualTo(3);
        assertThat(account(b).get("due").asString()).isEqualTo("100.00");
        assertThat(webhook("AC-not-ours", "X", "1.00", true)).isEqualTo(200);

        // EC-37 "never": no webhook; the status job finds the payment after a minute
        var upi2 = ok(send("POST", "/api/bills/" + b + "/payments/upi", "rita.reception", Map.of("amount", "60"))).body();
        String pay2 = upi2.get("payment").get("id").asString();
        fake.pay(upi2.get("payment").get("gatewayOrderId").asString());
        assertThat(job.checkWaiting()).isZero();                  // too soon
        clock.setIst(t0.plusMinutes(2));
        assertThat(job.checkWaiting()).isGreaterThanOrEqualTo(1);
        assertThat(ok(send("GET", "/api/bills/" + b + "/account", "rita.reception", null)).body().get("payments").get(3).get("status").asString()).isEqualTo("PAID");
        assertThat(account(b).get("due").asString()).isEqualTo("40.00");

        // stopping a UPI payment the patient has in fact paid is refused, and it counts
        var upi3 = ok(send("POST", "/api/bills/" + b + "/payments/upi", "rita.reception", Map.of("amount", "20"))).body();
        fake.pay(upi3.get("payment").get("gatewayOrderId").asString());
        assertThat(ok(send("POST", "/api/payments/" + upi3.get("payment").get("id").asString() + "/cancel", "rita.reception", Map.of("reason", "Will pay cash")))
            .body().get("status").asString()).isEqualTo("PAID");
        assertThat(account(b).get("due").asString()).isEqualTo("20.00");

        // EC-37 "late": stopped at the counter, paid in cash, then the gateway reports success: it still counts, shown as to refund
        var upi4 = ok(send("POST", "/api/bills/" + b + "/payments/upi", "rita.reception", Map.of("amount", "20"))).body();
        String order4 = upi4.get("payment").get("gatewayOrderId").asString();
        assertThat(ok(send("POST", "/api/payments/" + upi4.get("payment").get("id").asString() + "/cancel", "rita.reception", Map.of("reason", "Phone battery died")))
            .body().get("status").asString()).isEqualTo("FAILED");
        ok(send("POST", "/api/bills/" + b + "/payments/cash", "rita.reception", Map.of("amount", "20")));
        var acc = account(b);
        assertThat(acc.get("due").asString()).isEqualTo("0.00");
        assertThat(acc.get("pendingUpi").isNull()).isTrue();
        String gp4 = fake.pay(order4);
        assertThat(webhook(order4, gp4, "20.00", true)).isEqualTo(200);
        acc = account(b);
        assertThat(acc.get("toRefund").asString()).isEqualTo("20.00");   // DEV-042: the late ₹20 is in the patient's balance
        assertThat(acc.get("paid").asString()).isEqualTo("370.00");
        assertThat(send("POST", "/api/bills/" + b + "/payments/cash", "rita.reception", Map.of("amount", "1")).raw()).contains("more-than-due");

        // the excess is given back (BILL_CANCEL only), with its own number
        assertThat(send("POST", "/api/bills/" + b + "/refunds", "rita.reception", Map.of("amount", "20", "reason", "Paid twice")).status()).isEqualTo(403);
        assertThat(send("POST", "/api/bills/" + b + "/refunds", "ajay.admin", Map.of("amount", "21", "reason", "Paid twice")).raw()).contains("refund-too-big");
        var refund = ok(send("POST", "/api/bills/" + b + "/refunds", "ajay.admin", Map.of("amount", "20", "reason", "Paid twice"))).body();
        assertThat(refund.get("number").asString()).matches("[A-Z0-9]{1,4}/\\d{4}/\\d{6}");
        acc = account(b);
        assertThat(acc.get("toRefund").asString()).isEqualTo("0.00");
        assertThat(acc.get("paid").asString()).isEqualTo("370.00");

        // the receipt prints
        var page = raw("GET", "/api/payments/" + cash.get("id").asString() + "/receipt", "rita.reception", null, Map.of());
        assertThat(page.body()).contains("Receipt " + cash.get("number").asString()).contains("Received ₹100.00").contains("Pay Patient " + run);
        // payments are kept as written
        assertThat(org.assertj.core.api.Assertions.catchThrowable(() ->
            app.sql("UPDATE payment SET amount_paise = 1 WHERE bill_id = ?::uuid").param(b).update())).isNotNull();
    }

    @Test void creditNotesPayBillsOrComeBackInCashAndCancelledBillsAreRefunded() throws Exception {
        String p = patient();
        // a credit note of ₹140 and one of ₹50 from returns, written as the pharmacy would
        String loc = ok(send("POST", "/api/stock-locations", "ajay.admin", Map.of("name", "Pay store " + run, "kind", "DISPENSARY"))).body().get("id").asString();
        String[] notes = new String[2];
        long[] credits = {14000, 5000};
        for (int i = 0; i < 2; i++) {
            UUID d = UUID.randomUUID(), r = UUID.randomUUID();
            app.sql("""
                INSERT INTO dispensation (id, tenant_id, facility_id, number, patient_id, location_id, total_paise, group_id, dispensed_at, dispensed_by, dispensed_name)
                VALUES (?, ?, ?, ?, ?::uuid, ?::uuid, 17500, gen_random_uuid(), now(), 'pat', 'Pat')""")
                .params(d, TestData.TENANT_A, TestData.FACILITY_A, "DSP/P/" + run + i, p, loc).update();
            app.sql("""
                INSERT INTO dispense_return (id, tenant_id, facility_id, number, dispensation_id, location_id, credit_paise, reason, group_id, returned_at, returned_by, returned_name)
                VALUES (?, ?, ?, ?, ?, ?::uuid, ?, 'Back', gen_random_uuid(), now(), 'pat', 'Pat')""")
                .params(r, TestData.TENANT_A, TestData.FACILITY_A, "CN/P/" + run + i, d, loc, credits[i]).update();
            notes[i] = r.toString();
        }
        var list = ok(send("GET", "/api/patients/" + p + "/credit-notes", "rita.reception", null)).body();
        assertThat(list.findValuesAsString("id")).contains(notes[0], notes[1]);

        var bill = finalBill(p, false);   // ₹300
        String b = bill.get("id").asString();
        var cn = ok(send("POST", "/api/bills/" + b + "/payments/credit-note", "rita.reception", Map.of("creditNoteId", notes[0]))).body();
        assertThat(cn.get("method").asString()).isEqualTo("CREDIT_NOTE");
        assertThat(cn.get("amount").asString()).isEqualTo("140.00");
        assertThat(cn.get("creditNoteNumber").asString()).isEqualTo("CN/P/" + run + "0");
        assertThat(send("POST", "/api/bills/" + b + "/payments/credit-note", "rita.reception", Map.of("creditNoteId", notes[0])).raw()).contains("credit-note-used");
        assertThat(account(b).get("due").asString()).isEqualTo("160.00");
        // the second note back in cash, by an admin
        assertThat(send("POST", "/api/credit-notes/" + notes[1] + "/refund", "ajay.admin", Map.of("amount", "60", "reason", "Wants cash")).raw()).contains("refund-too-big");
        ok(send("POST", "/api/credit-notes/" + notes[1] + "/refund", "ajay.admin", Map.of("amount", "50", "reason", "Wants cash")));
        assertThat(ok(send("GET", "/api/patients/" + p + "/credit-notes", "rita.reception", null)).body().findValuesAsString("id")).doesNotContain(notes[0], notes[1]);

        // another patient's note cannot pay this bill
        String other = patient();
        String loc2 = loc;
        UUID d = UUID.randomUUID(), r = UUID.randomUUID();
        app.sql("""
            INSERT INTO dispensation (id, tenant_id, facility_id, number, patient_id, location_id, total_paise, group_id, dispensed_at, dispensed_by, dispensed_name)
            VALUES (?, ?, ?, ?, ?::uuid, ?::uuid, 1000, gen_random_uuid(), now(), 'pat', 'Pat')""").params(d, TestData.TENANT_A, TestData.FACILITY_A, "DSP/O/" + run, other, loc2).update();
        app.sql("""
            INSERT INTO dispense_return (id, tenant_id, facility_id, number, dispensation_id, location_id, credit_paise, reason, group_id, returned_at, returned_by, returned_name)
            VALUES (?, ?, ?, ?, ?, ?::uuid, 1000, 'Back', gen_random_uuid(), now(), 'pat', 'Pat')""").params(r, TestData.TENANT_A, TestData.FACILITY_A, "CN/O/" + run, d, loc2).update();
        assertThat(send("POST", "/api/bills/" + b + "/payments/credit-note", "rita.reception", Map.of("creditNoteId", r.toString())).raw()).contains("credit-note-other-patient");

        // a cancelled bill takes no payment; what was paid is refunded
        ok(send("POST", "/api/bills/" + b + "/payments/cash", "rita.reception", Map.of("amount", "60")));
        var latest = ok(send("GET", "/api/bills/" + b, "ajay.admin", null)).body();
        ok(send("POST", "/api/bills/" + b + "/cancel", "ajay.admin", Map.of("reason", "Wrong patient", "version", latest.get("version").asInt())));
        assertThat(send("POST", "/api/bills/" + b + "/payments/cash", "rita.reception", Map.of("amount", "1")).raw()).contains("bill-not-final");
        var acc = account(b);
        assertThat(acc.get("toRefund").asString()).isEqualTo("200.00");
        ok(send("POST", "/api/bills/" + b + "/refunds", "ajay.admin", Map.of("amount", "200", "reason", "Bill cancelled")));
        assertThat(account(b).get("toRefund").asString()).isEqualTo("0.00");
    }
}
