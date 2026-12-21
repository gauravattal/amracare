package in.amracare.selfreg;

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
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DEV-024 (handbook 9ai): "a patient self-registers by QR on a basic Android phone in under 2 minutes; ABHA fields
 * stored for later". The pages are plain HTML; the code to the mobile is the key.
 */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class SelfRegIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired TestClock.Settable clock;
    @Autowired NumberSeries numbers;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcClient jdbc;
    final HttpClient http = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    static final String A = TestData.FACILITY_A.toString();
    final String run = new Random().ints(8, 'a', 'z' + 1).collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString();

    @BeforeEach void setUp() {
        TestData.ensureSeeded();
        for (var s : Map.of("mrn", "TA1", "mrn-temp", "TT1").entrySet()) {
            try { numbers.configure(TestData.TENANT_A, TestData.FACILITY_A, s.getKey(), s.getValue()); }
            catch (UserError e) { if (!e.code().equals("series-exists")) throw e; }
        }
        clock.reset();
    }
    @AfterEach void tearDown() { clock.reset(); }

    record Res(int status, JsonNode body, String raw, HttpHeaders headers) {}
    Res send(String method, String path, String token, Object body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "application/json").header("X-Facility-Id", A);
        if (token != null) b.header("Authorization", "Bearer " + token);
        if (!method.equals("GET")) b.header("Idempotency-Key", "k-" + UUID.randomUUID());
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        var r = http.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        return new Res(r.statusCode(), r.body().isBlank() || r.body().startsWith("<") ? null : json.readTree(r.body()), r.body(), r.headers());
    }
    Res page(String path, Map<String, String> form) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        if (form == null) b.GET();
        else b.header("Content-Type", "application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(String.join("&",
            form.entrySet().stream().map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8)).toList())));
        var r = http.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        return new Res(r.statusCode(), null, r.body(), r.headers());
    }
    Res ok(Res r) { assertThat(r.status()).as(r.raw()).isBetween(200, 201); return r; }
    <T> T a(String sql, Class<T> type, Object... params) {
        return tx.execute(s -> {
            jdbc.sql("SELECT set_config('app.tenant_id', ?, true)").param(TestData.TENANT_A.toString()).query(String.class).single();
            return jdbc.sql(sql).params(params).query(type).single();
        });
    }
    static String phone10() { return "96" + String.format("%08d", Math.floorMod(System.nanoTime() / 1000, 100_000_000L)); }
    String link(String name) throws Exception {
        var made = ok(send("POST", "/api/selfreg-links", "ajay.admin", Map.of("name", name))).body();
        return URI.create(made.get("url").asString()).getPath();
    }
    Map<String, String> form(String name, String phone) {
        return new LinkedHashMap<>(Map.of("pageLang", "mr", "fullName", name, "phone", phone, "age", "34", "sex", "FEMALE", "lang", "mr",
            "locality", "Rajapeth", "abhaNumber", "", "abhaAddress", "", "agree", "yes"));
    }
    static String hidden(String html, String name) {
        var m = Pattern.compile("name=\"" + name + "\" value=\"([^\"]+)\"").matcher(html);
        assertThat(m.find()).as(name + " in " + html).isTrue();
        return m.group(1);
    }
    String codeFor(String request) { return a("SELECT params->>'code' FROM notification_message WHERE dedup_key = ?", String.class, "selfreg-code:" + request); }

    @Test void aPatientRegistersThemselvesOnTheClinicsQrFormWithTheirAbha() throws Exception {
        assertThat(send("POST", "/api/selfreg-links", "rita.reception", Map.of("name", "Poster")).status()).isEqualTo(403);
        String path = link("Poster at the desk " + run);
        assertThat(path).matches("/api/r/[A-Za-z0-9_-]{16}");

        var form = page(path, null);
        assertThat(form.status()).isEqualTo(200);
        assertThat(form.raw()).contains("<html lang=\"mr\"").contains("Hospital A").contains("रुग्ण म्हणून नोंदणी करा").doesNotContain("<script").doesNotContain("<img");
        assertThat(form.raw().getBytes(StandardCharsets.UTF_8).length).isLessThan(16 * 1024);
        assertThat(form.headers().firstValue("Content-Security-Policy").orElse("")).contains("default-src 'none'");
        assertThat(page(path + "?lang=en", null).raw()).contains("<html lang=\"en\"").contains("Register as a patient");

        String name = "Sunita Selfreg " + run, phone = phone10();
        var noAgree = form(name, phone); noAgree.remove("agree");
        var refused = page(path + "/start", noAgree);
        assertThat(refused.status()).isEqualTo(422);
        assertThat(refused.raw()).contains("संमतीसाठी चौकटीत खूण करा").contains("value=\"" + name + "\"");                // her answers kept
        var badAbha = form(name, phone); badAbha.put("abhaNumber", "1234");
        assertThat(page(path + "/start", badAbha).raw()).contains("ABHA नंबरमध्ये 14 अंक असतात");

        var good = form(name, phone); good.put("abhaNumber", "91-2345-6789-0123"); good.put("abhaAddress", "Sunita.P");
        var codePage = ok(page(path + "/start", good));
        assertThat(codePage.raw()).contains(phone.substring(6));
        String request = hidden(codePage.raw(), "request");
        assertThat(a("SELECT category FROM notification_message WHERE dedup_key = ?", String.class, "selfreg-code:" + request)).isEqualTo("otp");
        String otp = codeFor(request), wrong = otp.equals("000000") ? "111111" : "000000";
        var wrongPage = page(path + "/confirm", Map.of("pageLang", "mr", "request", request, "phoneEnd", phone.substring(6), "code", wrong));
        assertThat(wrongPage.status()).isEqualTo(422);
        assertThat(wrongPage.raw()).contains("हा कोड बरोबर नाही");

        var done = ok(page(path + "/confirm", Map.of("pageLang", "mr", "request", request, "phoneEnd", phone.substring(6), "code", otp)));
        assertThat(done.raw()).contains("तुमची नोंदणी झाली").contains("TA1/");
        String number = done.raw().replaceAll("(?s).*class=\"number\">([^<]+)<.*", "$1");
        String patient = a("SELECT id::text FROM patient WHERE mrn = ?", String.class, number);
        assertThat(a("SELECT full_name || '|' || registered_via || '|' || abha_number || '|' || abha_address || '|' || abha_status || '|' || registered_facility_id || '|' || preferred_language FROM patient WHERE id = ?::uuid",
            String.class, patient)).isEqualTo(name + "|SELF_QR|91234567890123|sunita.p@abdm|SELF_DECLARED|" + A + "|mr");
        assertThat(a("SELECT params->>'number' FROM notification_message WHERE dedup_key = ?", String.class, "selfreg-done:" + request)).isEqualTo(number);
        assertThat(a("SELECT action || ' ' || actor_id FROM audit_event WHERE entity_id = ?::uuid AND action LIKE 'patient.self%'", String.class, patient))
            .isEqualTo("patient.self_registered system:self-registration");
        // the desk sees the ABHA details on the record
        var detail = ok(send("GET", "/api/patients/" + patient, "rita.reception", null)).body();
        assertThat(detail.get("abhaNumber").asString()).isEqualTo("91234567890123");
        assertThat(detail.get("abhaStatus").asString()).isEqualTo("SELF_DECLARED");
        assertThat(detail.get("registeredVia").asString()).isEqualTo("SELF_QR");
        // confirming twice does nothing more
        assertThat(page(path + "/confirm", Map.of("pageLang", "mr", "request", request, "phoneEnd", phone.substring(6), "code", otp)).raw())
            .contains("तुमची नोंदणी आधीच झाली आहे");

        // the same person again (same mobile and name, another case): the same record, its ABHA kept
        var again = form(name.toUpperCase(Locale.ROOT), phone); again.put("abhaNumber", "11111111111111"); again.put("lang", "en"); again.put("pageLang", "en");
        String request2 = hidden(ok(page(path + "/start", again)).raw(), "request");
        var found = ok(page(path + "/confirm", Map.of("pageLang", "en", "request", request2, "phoneEnd", phone.substring(6), "code", codeFor(request2))));
        assertThat(found.raw()).contains("You were already registered").contains(number);
        assertThat(a("SELECT count(*) FROM patient WHERE phone = ?", Long.class, "+91" + phone)).isEqualTo(1);
        assertThat(a("SELECT abha_number FROM patient WHERE id = ?::uuid", String.class, patient)).isEqualTo("91234567890123");
    }

    @Test void codesExpireLinksStopAndMobilesAreLimited() throws Exception {
        String path = link("Gate " + run), phone = phone10();
        String request = hidden(ok(page(path + "/start", form("Ramesh Selfreg " + run, phone))).raw(), "request");
        clock.advance(Duration.ofMinutes(11));
        var late = page(path + "/confirm", Map.of("pageLang", "mr", "request", request, "phoneEnd", phone.substring(6), "code", codeFor(request)));
        assertThat(late.status()).isEqualTo(422);
        assertThat(late.raw()).contains("कोडची वेळ संपली").contains("name=\"fullName\"");                      // back to the form
        // three codes an hour per mobile
        ok(page(path + "/start", form("Ramesh Selfreg " + run, phone)));
        ok(page(path + "/start", form("Ramesh Selfreg " + run, phone)));
        assertThat(page(path + "/start", form("Ramesh Selfreg " + run, phone)).raw()).contains("आत्ता खूप कोड झाले");
        // a stopped link no longer opens
        var list = ok(send("GET", "/api/selfreg-links", "ajay.admin", null)).body();
        String id = null;
        for (JsonNode l : list) if (l.get("name").asString().equals("Gate " + run)) id = l.get("id").asString();
        ok(send("POST", "/api/selfreg-links/" + id + "/revoke", "ajay.admin", null));
        assertThat(page(path, null).status()).isEqualTo(404);
        assertThat(page("/api/r/AAAAAAAAAAAAAAAA", null).status()).isEqualTo(404);
    }
}
