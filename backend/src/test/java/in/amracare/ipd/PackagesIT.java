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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/** DEV-058 done-when: EC-41, a package overrun (a longer stay, extra items) (handbook 9ar). */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class PackagesIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired TestClock.Settable clock;
    @Autowired BedChargeJob job;
    @Autowired in.amracare.numbering.NumberSeries numbers;
    final HttpClient http = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    static final String A = TestData.FACILITY_A.toString();
    final String run = UUID.randomUUID().toString().substring(0, 6).toUpperCase(Locale.ROOT);
    static JdbcClient app;

    @BeforeEach void setUp() throws Exception {
        TestData.ensureSeeded();
        for (var s : Map.of("mrn", "TA1", "mrn-temp", "TT1").entrySet()) {
            try { numbers.configure(TestData.TENANT_A, TestData.FACILITY_A, s.getKey(), s.getValue()); }
            catch (in.amracare.shared.UserError e) { if (!e.code().equals("series-exists")) throw e; }
        }
        if (app == null) app = JdbcClient.create(new SingleConnectionDataSource(DatabaseIT.jdbcUrl(), "amracare_app", "amracare", true));
        app.sql("SELECT set_config('app.tenant_id', ?, false)").param(TestData.TENANT_A.toString()).query(String.class).single();
        clock.setIst(LocalDateTime.of(2027, 8, 2, 9, 0));
        int v = ok(send("GET", "/api/ipd-settings", "ajay.admin", null)).body().get("version").asInt();
        ok(send("PUT", "/api/ipd-settings", "ajay.admin", Map.of("bedDayRule", "CALENDAR_DAY", "minStayHours", 6, "version", v)));
    }
    @AfterEach void tearDown() { clock.reset(); }

    record Res(int status, JsonNode body, String raw) {}
    Res send(String method, String path, String token, Object body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "application/json");
        if (token != null) b.header("Authorization", "Bearer " + token).header("X-Facility-Id", A);
        if (!method.equals("GET")) b.header("Idempotency-Key", "k-" + UUID.randomUUID());
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        var r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        JsonNode n = r.headers().firstValue("Content-Type").orElse("").contains("json") && !r.body().isBlank() ? json.readTree(r.body()) : null;
        return new Res(r.statusCode(), n, r.body());
    }
    Res ok(Res r) { assertThat(r.status()).as(r.raw()).isBetween(200, 204); return r; }
    static String id(JsonNode n) { return n.get("id").asString(); }
    JsonNode bill(String adm) throws Exception { return ok(send("GET", "/api/admissions/" + adm + "/running-bill", "bina.billing", null)).body(); }
    static List<String> outside(JsonNode bill) {
        List<String> out = new ArrayList<>();
        for (var l : bill.get("stayPackage").get("lines")) out.add(l.get("description").asString().replaceAll(" \\(.*?\\)", "") + "=" + l.get("outside").asString() + (l.get("absorbed").asBoolean() ? " absorbed" : ""));
        return out;
    }

    @Test void ec41ItemsOutsideThePackageAreThePatientsAndTheOwnerCanAbsorbThem() throws Exception {
        // a ward with General (₹1,500 a day) and ICU beds, a ward store with gloves (₹5 a pair) and dressings (₹50 each)
        String gen = id(ok(send("POST", "/api/charge-items", "ajay.admin", Map.of("code", "PG" + run, "name", "Pkg general " + run, "kind", "ROOM", "price", "1500", "taxCategory", "EXEMPT"))).body());
        String genCls = id(ok(send("POST", "/api/bed-classes", "ajay.admin", Map.of("name", "Pkg General " + run, "chargeItemId", gen))).body());
        String w = id(ok(send("POST", "/api/wards", "ajay.admin", Map.of("name", "Package ward " + run, "kind", "GENERAL"))).body());
        String bed = id(ok(send("POST", "/api/wards/" + w + "/beds", "ajay.admin", Map.of("bedClassId", genCls, "codes", List.of("P1")))).body().get("beds").get(0));
        String store = id(ok(send("POST", "/api/stock-locations", "ajay.admin", Map.of("name", "Package store " + run, "kind", "WARD"))).body());
        String[] gloves = item("Gloves", "PAIR", "250", 50), dressing = item("Dressing", "PIECE", "500", 10);
        receive(store, gloves[1], 50);
        receive(store, dressing[1], 10);

        // a 3-day appendectomy package in General: ₹20,000, 4 pairs of gloves, ₹100 of other consumables
        assertThat(send("PUT", "/api/ipd-packages", "rita.reception", pkg(run, "20000", 3, genCls, gloves[0], null)).status()).isEqualTo(403);
        var p = ok(send("PUT", "/api/ipd-packages", "ajay.admin", pkg(run, "20000", 3, genCls, gloves[0], null))).body();
        assertThat(p.get("bedClassNames").get(0).asString()).isEqualTo("Pkg General " + run);
        assertThat(p.get("items").get(0).get("units").asLong()).isEqualTo(4);

        String doc = id(ok(send("POST", "/api/doctors", "ajay.admin", Map.of("fullName", "Dr. Package " + run, "specialty", "Surgery"))).body());
        String patient = id(ok(send("POST", "/api/patients", "rita.reception", Map.of("fullName", "Vinod Thakare " + run, "sex", "MALE", "ageYears", 34,
            "phone", "98076" + String.format("%05d", (System.nanoTime() / 1000) % 100000), "confirmedNew", true))).body());
        String adm = id(ok(send("POST", "/api/admissions", "rita.reception", Map.of("patientId", patient, "bedId", bed, "doctorId", doc, "reason", "Appendicitis"))).body());

        // without a package the bill is every charge; with it, the package price
        assertThat(bill(adm).get("total").asString()).isEqualTo("1500.00");
        var b = ok(send("POST", "/api/admissions/" + adm + "/package", "rita.reception", Map.of("packageId", id(p)))).body();
        assertThat(b.get("total").asString()).isEqualTo("20000.00");
        assertThat(b.get("stayPackage").get("lines")).isEmpty();

        // three days are inside it
        for (int d = 3; d <= 4; d++) { clock.setIst(LocalDateTime.of(2027, 8, d, 0, 5)); job.runFor(TestData.TENANT_A); }
        assertThat(bill(adm).get("total").asString()).isEqualTo("20000.00");

        // EC-41, extra items: 6 pairs (4 included, 2 from the allowance), then 3 dressings (₹150: ₹90 left of the allowance, ₹60 outside)
        ok(send("POST", "/api/admissions/" + adm + "/consumables", "nina.nurse", Map.of("locationId", store, "itemId", gloves[0], "qty", 6)));
        ok(send("POST", "/api/admissions/" + adm + "/consumables", "nina.nurse", Map.of("locationId", store, "itemId", dressing[0], "qty", 3)));
        b = bill(adm);
        assertThat(outside(b)).containsExactly("Dressing " + run + "=60.00");
        assertThat(b.get("total").asString()).isEqualTo("20060.00");

        // EC-41, a longer stay: day 4 is outside, listed separately as the patient's
        clock.setIst(LocalDateTime.of(2027, 8, 5, 0, 5));
        job.runFor(TestData.TENANT_A);
        b = bill(adm);
        assertThat(outside(b)).containsExactly("Dressing " + run + "=60.00", "Bed day 4 · Pkg General " + run + " · bed P1=1500.00");
        assertThat(b.get("stayPackage").get("outside").asString()).isEqualTo("1560.00");
        assertThat(b.get("total").asString()).isEqualTo("21560.00");
        String day4 = null;
        for (var l : b.get("stayPackage").get("lines")) if (l.get("description").asString().startsWith("Bed day 4")) day4 = l.get("chargeId").asString();

        // the owner absorbs day 4 (the hospital bears it); nobody else may, a covered line cannot be, nor one twice
        String day1 = app.sql("SELECT id::text FROM ipd_charge WHERE admission_id = ?::uuid AND kind = 'BED' AND bed_day = 1").param(adm).query(String.class).single();
        assertThat(send("POST", "/api/admissions/" + adm + "/charges/" + day4 + "/absorb", "bina.billing", Map.of("reason", "Surgeon's delay")).status()).isEqualTo(403);
        assertThat(send("POST", "/api/admissions/" + adm + "/charges/" + day4 + "/absorb", "ajay.admin", Map.of("reason", "Surgeon's delay")).status()).isEqualTo(403);
        assertThat(send("POST", "/api/admissions/" + adm + "/charges/" + day1 + "/absorb", "omkar.owner", Map.of("reason", "Inside")).raw()).contains("not-outside");
        b = ok(send("POST", "/api/admissions/" + adm + "/charges/" + day4 + "/absorb", "omkar.owner", Map.of("reason", "Surgeon's delay"))).body();
        assertThat(b.get("total").asString()).isEqualTo("20060.00");
        assertThat(outside(b)).containsExactly("Dressing " + run + "=60.00", "Bed day 4 · Pkg General " + run + " · bed P1=1500.00 absorbed");
        assertThat(b.get("stayPackage").get("absorbed").asString()).isEqualTo("1500.00");
        assertThat(send("POST", "/api/admissions/" + adm + "/charges/" + day4 + "/absorb", "omkar.owner", Map.of("reason", "Again")).raw()).contains("already-absorbed");
        String absorbedId = day4;
        assertThat(catchThrowable(() -> app.sql("DELETE FROM ipd_absorption WHERE charge_id = ?::uuid").param(absorbedId).update())).isNotNull();

        // changing the package later does not change this stay
        int v = ok(send("GET", "/api/ipd-packages", "ajay.admin", null)).body().findValues("code").stream().anyMatch(c -> c.asString().equals("APX" + run)) ? p.get("version").asInt() : 1;
        ok(send("PUT", "/api/ipd-packages", "ajay.admin", pkg(run, "25000", 5, genCls, gloves[0], v)));
        assertThat(bill(adm).get("total").asString()).isEqualTo("20060.00");

        // the family sees the same total
        String phone = "+9198077" + String.format("%05d", (System.nanoTime() / 1000) % 100000);
        String fb = ok(send("GET", "/api/settings/notifications", "ajay.admin", null)).body().get("fallback").asString();
        ok(send("PUT", "/api/settings/notifications", "ajay.admin", Map.of("fallback", "WHATSAPP_SMS")));
        ok(send("POST", "/api/admissions/" + adm + "/family-links", "rita.reception", Map.of("phone", phone, "language", "en")));
        ok(send("PUT", "/api/settings/notifications", "ajay.admin", Map.of("fallback", fb)));
        String url = app.sql("SELECT params->>'link' FROM notification_message WHERE template_code = 'ipd.family_bill' AND phone = ? ORDER BY created_at DESC LIMIT 1").param(phone).query(String.class).single();
        String page = ok(send("GET", url.substring(url.indexOf("/api/f/")) + "?lang=en", null, null)).raw();
        assertThat(page).contains("Total so far: <strong>₹20060.00</strong>").contains("Package").contains("₹20000.00").contains("Outside the package");

        // without the package again: every charge (4 days, 6 pairs, 3 dressings)
        b = ok(send("POST", "/api/admissions/" + adm + "/package/remove", "rita.reception", null)).body();
        assertThat(b.get("total").asString()).isEqualTo("6180.00");
        assertThat(b.hasNonNull("stayPackage")).isFalse();
    }

    Map<String, Object> pkg(String run, String price, int days, String cls, String gloves, Integer version) {
        Map<String, Object> m = new HashMap<>(Map.of("code", "APX" + run, "name", "Appendectomy " + run, "price", price, "taxCategory", "EXEMPT", "sacCode", "999312",
            "bedDays", days, "bedClassIds", List.of(cls), "consumableAllowance", "100", "items", List.of(Map.of("itemId", gloves, "units", 4))));
        if (version != null) m.put("version", version);
        return m;
    }
    /** A consumable with one batch; MRP per pack of {@code packUnits}. Returns {item, batch}. */
    String[] item(String name, String unit, String mrp, int packUnits) throws Exception {
        var it = ok(send("POST", "/api/stock-items", "pat.pharmacist", Map.of("name", name + " " + run, "kind", "CONSUMABLE", "baseUnit", unit, "allowLoose", true, "gstRate", 12,
            "packs", List.of(Map.of("name", "One", "units", 1), Map.of("name", "Pack", "units", packUnits))))).body();
        String pack = null;
        for (var pk : it.get("packs")) if (pk.get("name").asString().equals("Pack")) pack = id(pk);
        var bt = ok(send("POST", "/api/stock-items/" + id(it) + "/batches", "pat.pharmacist", Map.of("batchNo", "K" + run, "expiry", "2029-01", "mrp", mrp, "mrpPackId", pack))).body();
        return new String[]{id(it), id(bt.get("batches").get(0))};
    }
    void receive(String loc, String batch, long qty) throws Exception {
        ok(send("POST", "/api/stock/receive", "pat.pharmacist", Map.of("locationId", loc, "batchId", batch, "qty", qty, "unitCost", "2", "reason", "Opening")));
    }
}
