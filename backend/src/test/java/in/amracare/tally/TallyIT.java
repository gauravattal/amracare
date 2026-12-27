package in.amracare.tally;

import in.amracare.numbering.NumberSeries;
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
import org.w3c.dom.Element;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.*;
import java.time.*;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/** DEV-082 done-when: imports cleanly into a test Tally company (handbook 9bf). Here: a period's bills, a discount
 *  credit note, cash receipts and a goods receipt become balanced vouchers on ledgers that are all in the masters,
 *  in well-formed Tally XML; a period is not exported twice by mistake; only TALLY_EXPORT may export. */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class TallyIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired TestClock.Settable clock;
    @Autowired NumberSeries numbers;
    final HttpClient http = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    static final String A = TestData.FACILITY_A.toString();
    static int phone = 0;
    final String run = UUID.randomUUID().toString().substring(0, 6).toUpperCase(Locale.ROOT);
    final LocalDate day = LocalDate.of(2031, 1, 1).plusDays(new Random().nextInt(1500));

    @BeforeEach void setUp() {
        TestData.ensureSeeded();
        for (var s : Map.of("mrn", "TA1", "mrn-temp", "TT1").entrySet()) {
            try { numbers.configure(TestData.TENANT_A, TestData.FACILITY_A, s.getKey(), s.getValue()); }
            catch (in.amracare.shared.UserError e) { if (!e.code().equals("series-exists")) throw e; }
        }
        clock.setIst(day.atTime(11, 0));
    }
    @AfterEach void tearDown() { clock.reset(); }

    record Res(int status, JsonNode body, String raw, String type) {}
    Res send(String method, String path, String token, Object body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "application/json").header("X-Facility-Id", A)
            .header("Authorization", "Bearer " + token);
        if (!method.equals("GET")) b.header("Idempotency-Key", "k-" + UUID.randomUUID());
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        var r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        String type = r.headers().firstValue("Content-Type").orElse("");
        return new Res(r.statusCode(), type.contains("json") && !r.body().isBlank() ? json.readTree(r.body()) : null, r.body(), type);
    }
    Res ok(Res r) { assertThat(r.status()).as(r.raw()).isBetween(200, 204); return r; }
    static String id(JsonNode n) { return n.get("id").asString(); }

    JsonNode finalBill() throws Exception {
        String p = id(ok(send("POST", "/api/patients", "rita.reception", Map.of("fullName", "Tally Patient " + run, "sex", "MALE", "ageYears", 50,
            "phone", "98070" + String.format("%05d", (System.nanoTime() / 1000 + ++phone) % 100000), "confirmedNew", true))).body());
        ok(send("POST", "/api/charge-items/starter", "ajay.admin", null));
        Map<String, String> c = new HashMap<>();
        for (var x : ok(send("GET", "/api/charge-items", "bina.billing", null)).body()) c.put(x.get("code").asString(), x.get("id").asString());
        var b = ok(send("POST", "/api/bills", "bina.billing", Map.of("patientId", p))).body();
        b = ok(send("POST", "/api/bills/" + id(b) + "/charges", "bina.billing", Map.of("chargeItemId", c.get("OPD-CONSULT"), "qty", 1, "version", b.get("version").asInt()))).body();
        b = ok(send("POST", "/api/bills/" + id(b) + "/charges", "bina.billing", Map.of("chargeItemId", c.get("OTH-COPY"), "qty", 7, "version", b.get("version").asInt()))).body();
        return ok(send("POST", "/api/bills/" + id(b) + "/finalise", "bina.billing", Map.of("version", b.get("version").asInt()))).body();
    }

    @Test void aPeriodBecomesBalancedTallyVouchersOnLedgersInTheMasters() throws Exception {
        String from = day.toString(), to = day.toString();
        assertThat(send("GET", "/api/tally/preview?from=" + from + "&to=" + to, "rita.reception", null).status()).isEqualTo(403);

        // two bills, ₹370 each; the first paid in cash and discounted ₹37 (approved by the owner); the second half paid
        var b1 = finalBill(); var b2 = finalBill();
        ok(send("POST", "/api/bills/" + id(b1) + "/payments/cash", "rita.reception", Map.of("amount", "370")));
        ok(send("POST", "/api/bills/" + id(b2) + "/payments/cash", "rita.reception", Map.of("amount", "185")));
        var cn = ok(send("POST", "/api/bills/" + id(b1) + "/credit-notes", "bina.billing", Map.of("amount", "37", "reason", "Senior citizen"))).body();
        ok(send("POST", "/api/bill-credit-notes/" + id(cn) + "/approve", "omkar.owner", Map.of()));

        // goods received: 2 boxes at ₹500 + 12% GST = ₹1,120 from a Maharashtra supplier (CGST + SGST)
        var item = ok(send("POST", "/api/stock-items", "pat.pharmacist", Map.of("name", "Tally tablets " + run, "kind", "CONSUMABLE", "baseUnit", "TABLET",
            "allowLoose", true, "gstRate", 12, "packs", List.of(Map.of("name", "Strip", "units", 10), Map.of("name", "Box", "units", 100))))).body();
        String box = null, strip = null;
        for (var p : item.get("packs")) { if (p.get("name").asString().equals("Box")) box = id(p); else strip = id(p); }
        String sup = id(ok(send("POST", "/api/suppliers", "pat.pharmacist", Map.of("name", "Vidarbha & Sons " + run, "gstin", "27AAPFU0939F1ZV"))).body());
        String loc = id(ok(send("POST", "/api/stock-locations", "ajay.admin", Map.of("name", "Tally store " + run, "kind", "STORE"))).body());
        ok(send("POST", "/api/grns", "pat.pharmacist", Map.of("supplierId", sup, "locationId", loc, "invoiceNo", "VS-" + run, "invoiceDate", day.minusDays(2).toString(),
            "invoiceTotal", "1120", "lines", List.of(Map.of("itemId", id(item), "packId", box, "qtyPacks", 2, "freePacks", 0, "rate", "500", "gstRate", "12",
                "batchNo", "t" + run.toLowerCase(Locale.ROOT), "expiry", day.plusYears(2).toString().substring(0, 7), "mrp", "80", "mrpPackId", strip)))));

        // the preview: counts and totals
        var pre = ok(send("GET", "/api/tally/preview?from=" + from + "&to=" + to, "bina.billing", null)).body();
        assertThat(pre.get("problems").size()).as(pre.toString()).isZero();
        Map<String, String> counts = new HashMap<>();
        for (var c : pre.get("counts")) counts.put(c.get("type").asString(), c.get("vouchers").asInt() + " " + c.get("amount").asString());
        assertThat(counts).containsEntry("Sales", "2 740.00").containsEntry("Receipt", "2 555.00").containsEntry("Credit Note", "1 37.00")
            .containsEntry("Purchase", "1 1120.00").containsEntry("Payment", "0 0.00");

        // the export, and its two files
        var ex = ok(send("POST", "/api/tally/exports", "bina.billing", Map.of("from", from, "to", to))).body();
        assertThat(ex.get("sales").asString()).isEqualTo("740.00");
        assertThat(ex.get("receipts").asString()).isEqualTo("555.00");
        assertThat(ex.get("purchases").asString()).isEqualTo("1120.00");
        var masters = ok(send("GET", "/api/tally/exports/" + id(ex) + "/masters", "bina.billing", null));
        var vouchers = ok(send("GET", "/api/tally/exports/" + id(ex) + "/vouchers", "bina.billing", null));
        assertThat(vouchers.type()).contains("xml");
        var mdoc = TallyXmlTest.parse(masters.raw());
        var vdoc = TallyXmlTest.parse(vouchers.raw());
        Map<String, String> parents = new HashMap<>();
        var ls = mdoc.getElementsByTagName("LEDGER");
        for (int i = 0; i < ls.getLength(); i++) {
            var l = (Element) ls.item(i);
            parents.put(l.getAttribute("NAME"), l.getElementsByTagName("PARENT").item(0).getTextContent());
        }
        assertThat(parents).containsEntry("Patients", "Sundry Debtors").containsEntry("Cash", "Cash-in-Hand").containsEntry("Consultation fees", "Sales Accounts")
            .containsEntry("Bill discounts and cancellations", "Sales Accounts").containsEntry("Purchases 12%", "Purchase Accounts")
            .containsEntry("Input CGST 6%", "Duties & Taxes").containsEntry("Input SGST 6%", "Duties & Taxes").containsEntry("Vidarbha & Sons " + run, "Sundry Creditors");
        assertThat(masters.raw()).contains("Vidarbha &amp; Sons");
        assertThat(masters.raw()).doesNotContain("Tally Patient");   // no patient names in the files
        assertThat(vouchers.raw()).doesNotContain("Tally Patient");

        var vs = vdoc.getElementsByTagName("VOUCHER");
        assertThat(vs.getLength()).isEqualTo(6);
        Map<String, BigDecimal> purchase = new HashMap<>();
        for (int i = 0; i < vs.getLength(); i++) {
            var v = (Element) vs.item(i);
            var es = v.getElementsByTagName("ALLLEDGERENTRIES.LIST");
            BigDecimal sum = BigDecimal.ZERO;
            for (int j = 0; j < es.getLength(); j++) {
                var e = (Element) es.item(j);
                String ledger = e.getElementsByTagName("LEDGERNAME").item(0).getTextContent();
                BigDecimal amount = new BigDecimal(e.getElementsByTagName("AMOUNT").item(0).getTextContent());
                boolean debit = e.getElementsByTagName("ISDEEMEDPOSITIVE").item(0).getTextContent().equals("Yes");
                assertThat(debit).as(ledger).isEqualTo(amount.signum() < 0);
                assertThat(parents).as("ledger " + ledger + " is in the masters").containsKey(ledger);
                sum = sum.add(amount);
                if (v.getAttribute("VCHTYPE").equals("Purchase")) purchase.put(ledger, amount);
            }
            assertThat(sum.signum()).as("voucher " + v.getElementsByTagName("VOUCHERNUMBER").item(0).getTextContent() + " balances").isZero();
            assertThat(v.getElementsByTagName("DATE").item(0).getTextContent())
                .isEqualTo((v.getAttribute("VCHTYPE").equals("Purchase") ? day.minusDays(2) : day).format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE));
        }
        assertThat(purchase).containsEntry("Vidarbha & Sons " + run, new BigDecimal("1120.00")).containsEntry("Purchases 12%", new BigDecimal("-1000.00"))
            .containsEntry("Input CGST 6%", new BigDecimal("-60.00")).containsEntry("Input SGST 6%", new BigDecimal("-60.00"));

        // the same files on a second download, even after more billing that day
        clock.setIst(day.atTime(15, 0));
        finalBill();
        assertThat(ok(send("GET", "/api/tally/exports/" + id(ex) + "/vouchers", "bina.billing", null)).raw()).isEqualTo(vouchers.raw());

        // the period again: refused unless asked for on purpose
        assertThat(send("POST", "/api/tally/exports", "bina.billing", Map.of("from", from, "to", to)).raw()).contains("tally-overlap");
        var pre2 = ok(send("GET", "/api/tally/preview?from=" + from + "&to=" + to, "bina.billing", null)).body();
        assertThat(pre2.get("earlier").get(0).get("id").asString()).isEqualTo(id(ex));
        assertThat(send("POST", "/api/tally/exports", "bina.billing", Map.of("from", from, "to", day.plusDays(1).toString())).raw()).contains("bad-period");
        assertThat(send("GET", "/api/tally/exports", "pat.pharmacist", null).status()).isEqualTo(403);
    }

    @Test void ledgerNamesAreTheHospitals() throws Exception {
        var s = ok(send("GET", "/api/tally/settings", "omkar.owner", null)).body();
        Map<String, Object> ledgers = json.convertValue(s.get("ledgers"), Map.class);
        ledgers.put("cash", "Cash at OPD counter");
        int version = s.get("version").asInt();
        var saved = ok(send("PUT", "/api/tally/settings", "omkar.owner", Map.of("company", "Shree Sai Hospital", "ledgers", ledgers, "version", version))).body();
        assertThat(saved.get("ledgers").get("cash").asString()).isEqualTo("Cash at OPD counter");
        ledgers.put("card", "Cash at OPD counter");
        assertThat(send("PUT", "/api/tally/settings", "omkar.owner", Map.of("ledgers", ledgers, "version", saved.get("version").asInt())).raw()).contains("ledger-twice");
        ledgers.put("card", "Bad <name>");
        assertThat(send("PUT", "/api/tally/settings", "omkar.owner", Map.of("ledgers", ledgers, "version", saved.get("version").asInt())).status()).isEqualTo(400);
        assertThat(send("PUT", "/api/tally/settings", "omkar.owner", Map.of("ledgers", ledgers, "version", version)).status()).isIn(400, 422);
        // back to the defaults for other tests
        ledgers.put("cash", "Cash"); ledgers.put("card", "Card collections");
        ok(send("PUT", "/api/tally/settings", "omkar.owner", Map.of("ledgers", ledgers, "version", saved.get("version").asInt())));
    }
}
