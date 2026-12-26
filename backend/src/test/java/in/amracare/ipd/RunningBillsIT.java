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
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/** DEV-057 done-when: the family sees the same total as the desk (handbook 9aq). */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class RunningBillsIT extends DatabaseIT {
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
        for (var s : Map.of("mrn", "TA1", "mrn-temp", "TT1", "receipt", "RC1").entrySet()) {
            try { numbers.configure(TestData.TENANT_A, TestData.FACILITY_A, s.getKey(), s.getValue()); }
            catch (in.amracare.shared.UserError e) { if (!e.code().equals("series-exists")) throw e; }
        }
        if (app == null) app = JdbcClient.create(new SingleConnectionDataSource(DatabaseIT.jdbcUrl(), "amracare_app", "amracare", true));
        app.sql("SELECT set_config('app.tenant_id', ?, false)").param(TestData.TENANT_A.toString()).query(String.class).single();
        clock.setIst(LocalDateTime.of(2027, 7, 5, 10, 0));
        setting("CALENDAR_DAY", "2000");
    }
    @AfterEach void tearDown() throws Exception { clock.reset(); setting("CALENDAR_DAY", "5000"); }

    record Res(int status, JsonNode body, String raw, HttpHeaders headers) {}
    Res send(String method, String path, String token, Object body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "application/json");
        if (token != null) b.header("Authorization", "Bearer " + token).header("X-Facility-Id", A);
        if (!method.equals("GET")) b.header("Idempotency-Key", "k-" + UUID.randomUUID());
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        var r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        JsonNode n = null;
        if (r.headers().firstValue("Content-Type").orElse("").contains("json") && !r.body().isBlank()) n = json.readTree(r.body());
        return new Res(r.statusCode(), n, r.body(), r.headers());
    }
    Res ok(Res r) { assertThat(r.status()).as(r.raw()).isBetween(200, 204); return r; }
    static String id(JsonNode n) { return n.get("id").asString(); }
    void setting(String rule, String low) throws Exception {
        int v = ok(send("GET", "/api/ipd-settings", "ajay.admin", null)).body().get("version").asInt();
        ok(send("PUT", "/api/ipd-settings", "ajay.admin", Map.of("bedDayRule", rule, "minStayHours", 6, "version", v, "lowDeposit", low)));
    }
    void at(int day, int h, int m) { clock.setIst(LocalDateTime.of(2027, 7, day, h, m)); }

    /** An admitted patient in a ₹1,500 bed; returns {admission, patient}. */
    String[] admitted() throws Exception {
        String item = id(ok(send("POST", "/api/charge-items", "ajay.admin", Map.of("code", "RB" + run, "name", "Ward bed " + run, "kind", "ROOM", "price", "1500", "taxCategory", "EXEMPT"))).body());
        String cls = id(ok(send("POST", "/api/bed-classes", "ajay.admin", Map.of("name", "Ward " + run, "chargeItemId", item))).body());
        String w = id(ok(send("POST", "/api/wards", "ajay.admin", Map.of("name", "Running bill ward " + run, "kind", "GENERAL"))).body());
        String bed = id(ok(send("POST", "/api/wards/" + w + "/beds", "ajay.admin", Map.of("bedClassId", cls, "codes", List.of("R1")))).body().get("beds").get(0));
        String doc = id(ok(send("POST", "/api/doctors", "ajay.admin", Map.of("fullName", "Dr. Running " + run, "specialty", "General Medicine"))).body());
        String p = id(ok(send("POST", "/api/patients", "rita.reception", Map.of("fullName", "Kamal Bhagat " + run, "sex", "MALE", "ageYears", 58,
            "phone", "98074" + String.format("%05d", (System.nanoTime() / 1000) % 100000), "confirmedNew", true))).body());
        String adm = id(ok(send("POST", "/api/admissions", "rita.reception", Map.of("patientId", p, "bedId", bed, "doctorId", doc, "reason", "Fever"))).body());
        return new String[]{adm, p};
    }
    JsonNode desk(String adm) throws Exception { return ok(send("GET", "/api/admissions/" + adm + "/running-bill", "bina.billing", null)).body(); }
    String family(String code) throws Exception { return ok(send("GET", "/api/f/" + code + "?lang=en", null, null)).raw(); }
    /** A figure on the family page, by its label. */
    static String shown(String page, String label) {
        var m = Pattern.compile(Pattern.quote(label) + "[^:]*: (?:<strong>)?₹([0-9.,-]+)").matcher(page);
        return m.find() ? m.group(1) : null;
    }
    void deposit(String patient, String amount) throws Exception {
        ok(send("POST", "/api/patients/" + patient + "/advances/cash", "bina.billing", Map.of("amount", amount)));
    }
    long alerts(String adm, String state) {
        return app.sql("SELECT count(*) FROM ipd_deposit_alert WHERE admission_id = ?::uuid AND state = ?").params(adm, state).query(Long.class).single();
    }
    long messages(String template, String phone) {
        return app.sql("SELECT count(*) FROM notification_message WHERE template_code = ? AND phone = ?").params(template, phone).query(Long.class).single();
    }
    void sameOnBoth(String adm, String code) throws Exception {
        JsonNode d = desk(adm);
        String page = family(code);
        assertThat(shown(page, "Total so far")).isEqualTo(d.get("total").asString());
        assertThat(shown(page, "Deposit paid")).isEqualTo(d.get("held").asString());
        if (d.get("left").asString().startsWith("-")) assertThat(shown(page, "To pay now")).isEqualTo(d.get("toPay").asString());
        else assertThat(shown(page, "Deposit left")).isEqualTo(d.get("left").asString());
        assertThat(shown(page, "Bed charges (" + d.get("bedDays").asInt() + " days)")).isEqualTo(d.get("bedCharges").asString());
    }

    @Test void theFamilySeesTheSameTotalAsTheDesk() throws Exception {
        String[] a = admitted();
        String adm = a[0], patient = a[1];

        // admitted: day 1 charged, nothing paid yet; no alert until a deposit is taken
        JsonNode d = desk(adm);
        assertThat(d.get("total").asString()).isEqualTo("1500.00");
        assertThat(d.get("noDeposit").asBoolean()).isTrue();
        assertThat(d.get("low").asBoolean()).isFalse();
        assertThat(alerts(adm, "LOW")).isZero();

        // a ₹5,000 deposit; the family is sent the link
        deposit(patient, "5000");
        d = desk(adm);
        assertThat(d.get("held").asString()).isEqualTo("5000.00");
        assertThat(d.get("left").asString()).isEqualTo("3500.00");
        assertThat(d.get("deposits")).hasSize(1);
        String phone = "+9198075" + String.format("%05d", (System.nanoTime() / 1000) % 100000);
        // with messages to people without the app switched off, the link is refused rather than "sent"
        String before = ok(send("GET", "/api/settings/notifications", "ajay.admin", null)).body().get("fallback").asString();
        ok(send("PUT", "/api/settings/notifications", "ajay.admin", Map.of("fallback", "NONE")));
        assertThat(send("POST", "/api/admissions/" + adm + "/family-links", "rita.reception", Map.of("phone", phone, "language", "en")).raw()).contains("messages-off");
        ok(send("PUT", "/api/settings/notifications", "ajay.admin", Map.of("fallback", before.equals("NONE") ? "WHATSAPP_SMS" : before)));
        var link = ok(send("POST", "/api/admissions/" + adm + "/family-links", "rita.reception", Map.of("phone", phone, "language", "en"))).body();
        assertThat(link.get("active").asBoolean()).isTrue();
        assertThat(link.get("phone").asString()).contains("xxxxx");
        String url = app.sql("SELECT params->>'link' FROM notification_message WHERE template_code = 'ipd.family_bill' AND phone = ? ORDER BY created_at DESC LIMIT 1")
            .param(phone).query(String.class).single();
        String code = url.substring(url.lastIndexOf('/') + 1);
        assertThat(app.sql("SELECT count(*) FROM family_link WHERE code_hash = ?").param(code).query(Long.class).single()).isZero();   // only its SHA-256

        // the page: the same figures, initials not the name, plain HTML with the patient pages' headers
        var page = send("GET", "/api/f/" + code + "?lang=en", null, null);
        assertThat(page.status()).isEqualTo(200);
        assertThat(page.raw()).contains("K. B. ").doesNotContain("Kamal").doesNotContain("<script").doesNotContain("<img");
        assertThat(page.headers().firstValue("Content-Security-Policy").orElse("")).startsWith("default-src 'none'");
        assertThat(page.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        assertThat(page.raw().getBytes(java.nio.charset.StandardCharsets.UTF_8).length).isLessThan(16_000);
        sameOnBoth(adm, code);
        assertThat(send("GET", "/api/f/" + "x".repeat(22), null, null).status()).isEqualTo(404);
        assertThat(send("GET", "/api/f/" + code + "?lang=mr", null, null).raw()).contains("आतापर्यंत एकूण");

        // day 2 (₹3,000 charged, ₹2,000 left): at the level, not below it
        at(6, 0, 1);
        job.runFor(TestData.TENANT_A);
        sameOnBoth(adm, code);
        assertThat(desk(adm).get("low").asBoolean()).isFalse();

        // day 3 (₹4,500, ₹500 left): below ₹2,000, so the drop is recorded once and the family told once
        at(7, 0, 1);
        job.runFor(TestData.TENANT_A);
        job.runFor(TestData.TENANT_A);
        d = desk(adm);
        assertThat(d.get("low").asBoolean()).isTrue();
        assertThat(d.get("left").asString()).isEqualTo("500.00");
        assertThat(alerts(adm, "LOW")).isEqualTo(1);
        assertThat(messages("ipd.low_deposit", phone)).isEqualTo(1);
        assertThat(family(code)).contains("The deposit is running low.");
        var low = ok(send("GET", "/api/ipd/low-deposits", "rita.reception", null)).body();
        assertThat(low.findValuesAsString("admissionId")).contains(adm);
        sameOnBoth(adm, code);

        // day 4: more is owed than held; the page says what to pay, the same as the desk
        at(8, 0, 1);
        job.runFor(TestData.TENANT_A);
        assertThat(desk(adm).get("toPay").asString()).isEqualTo("1000.00");
        sameOnBoth(adm, code);
        assertThat(messages("ipd.low_deposit", phone)).isEqualTo(1);                                 // still the same drop

        // a new deposit brings it back: recorded at the next run, off the list
        deposit(patient, "5000");
        job.runFor(TestData.TENANT_A);
        assertThat(alerts(adm, "OK")).isEqualTo(1);
        assertThat(ok(send("GET", "/api/ipd/low-deposits", "rita.reception", null)).body().findValuesAsString("admissionId")).doesNotContain(adm);
        sameOnBoth(adm, code);
        assertThat(desk(adm).get("deposits")).hasSize(2);

        // who may: the nurse reads the bill but does not send links; a doctor neither
        ok(send("GET", "/api/admissions/" + adm + "/running-bill", "nina.nurse", null));
        assertThat(send("POST", "/api/admissions/" + adm + "/family-links", "nina.nurse", Map.of("phone", phone, "language", "en")).status()).isEqualTo(403);
        assertThat(send("GET", "/api/admissions/" + adm + "/running-bill", "dev.doctor", null).status()).isEqualTo(403);
        assertThat(send("POST", "/api/admissions/" + adm + "/family-links", "rita.reception", Map.of("phone", "12345", "language", "en")).raw()).contains("bad-phone");

        // a stopped link shows nothing
        ok(send("POST", "/api/admissions/" + adm + "/family-links/" + id(link) + "/stop", "rita.reception", null));
        assertThat(send("GET", "/api/f/" + code, null, null).status()).isEqualTo(404);
        assertThat(ok(send("GET", "/api/admissions/" + adm + "/family-links", "rita.reception", null)).body().get(0).get("active").asBoolean()).isFalse();

        // the alert history and links are insert-only for the app
        assertThat(org.assertj.core.api.Assertions.catchThrowable(() -> app.sql("DELETE FROM ipd_deposit_alert WHERE admission_id = ?::uuid").param(adm).update())).isNotNull();
        assertThat(org.assertj.core.api.Assertions.catchThrowable(() -> app.sql("UPDATE family_link SET code_hash = 'x' WHERE admission_id = ?::uuid").param(adm).update())).isNotNull();
    }
}
