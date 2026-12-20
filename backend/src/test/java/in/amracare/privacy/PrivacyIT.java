package in.amracare.privacy;

import in.amracare.shared.Lang;
import in.amracare.notification.NotificationRequest;
import in.amracare.notification.Notifications;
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
import java.net.http.*;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * DEV-045 (handbook 9ac): the request workflow behind docs/legal/dpdp-checklist.md, end to end on a real database.
 * Notice set up and published in three languages; consent recorded at the desk, changed and withdrawn; withdrawal
 * stops messages and offers need a yes; access, correction, erasure requests due in 90 days, answered only after an
 * identity check, the summary page, erasure keeping records as the law requires; the same from the patient app.
 */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class PrivacyIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired TestClock.Settable clock;
    @Autowired in.amracare.numbering.NumberSeries numbers;
    @Autowired Notifications notifications;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcClient jdbc;
    final HttpClient http = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    static final String A = TestData.FACILITY_A.toString();
    static int seq = 0;
    final String run = UUID.randomUUID().toString().substring(0, 6).toUpperCase(Locale.ROOT);
    static final LocalDate DAY = LocalDate.of(2027, 6, 1);

    @BeforeEach void setUp() throws Exception {
        TestData.ensureSeeded();
        for (var s : Map.of("mrn", "TA1", "mrn-temp", "TT1").entrySet()) {
            try { numbers.configure(TestData.TENANT_A, TestData.FACILITY_A, s.getKey(), s.getValue()); }
            catch (in.amracare.shared.UserError e) { if (!e.code().equals("series-exists")) throw e; }
        }
        clock.setIst(DAY.atTime(10, 0));
        ok(send("PUT", "/api/privacy/settings", "ajay.admin", settings()));
        ok(send("POST", "/api/privacy/notice", "ajay.admin", texts(ok(send("GET", "/api/privacy/notice", "ajay.admin", null)).body())));
    }
    @AfterEach void tearDown() { clock.reset(); }

    static Map<String, Object> settings() {
        return Map.of("officerName", "Dr. Kavita Joshi", "officerPhone", "+919822000111", "officerEmail", "privacy@saiclinic.example",
            "website", "https://saiclinic.example/privacy", "recordYears", 3, "billYears", 8, "processors", "AmraCare (software and hosting), Meta WhatsApp, an SMS provider, Cashfree payments");
    }
    static Map<String, Object> texts(JsonNode n) { return Map.of("en", n.get("en").asString(), "mr", n.get("mr").asString(), "hi", n.get("hi").asString()); }

    record Res(int status, JsonNode body, String raw) {}
    Res send(String method, String path, String token, Object body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "application/json").header("X-Facility-Id", A);
        if (token != null) b.header("Authorization", "Bearer " + token);
        if (!method.equals("GET") && token != null) b.header("Idempotency-Key", "k-" + UUID.randomUUID());
        String s = body == null ? null : json.writeValueAsString(body);
        b.method(method, s == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(s));
        var r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        boolean isJson = r.headers().firstValue("Content-Type").orElse("").contains("json");
        return new Res(r.statusCode(), isJson && !r.body().isBlank() ? json.readTree(r.body()) : null, r.body());
    }
    Res ok(Res r) { assertThat(r.status()).as(r.raw()).isBetween(200, 204); return r; }
    static String code(Res r) { return r.body() == null || r.body().get("code") == null ? r.raw() : r.body().get("code").asString(); }

    String phone10() { return "98071" + String.format("%05d", (System.nanoTime() / 1000 + ++seq) % 100000); }
    String patient(String phone10, String lang) throws Exception {
        return ok(send("POST", "/api/patients", "rita.reception", Map.of("fullName", "Privacy Patient " + run, "sex", "FEMALE", "ageYears", 35,
            "phone", phone10, "locality", "Camp", "preferredLanguage", lang, "confirmedNew", true))).body().get("id").asString();
    }
    JsonNode consent(JsonNode privacy, String purpose) {
        for (var c : privacy.get("consents")) if (c.get("purpose").asString().equals(purpose)) return c;
        throw new AssertionError(purpose);
    }

    @Test void theHospitalSetsUpAndPublishesItsNotice() throws Exception {
        assertThat(send("GET", "/api/privacy/notice", "rita.reception", null).status()).isEqualTo(403);
        assertThat(send("PUT", "/api/privacy/settings", "rita.reception", settings()).status()).isEqualTo(403);
        var bad = new HashMap<>(settings()); bad.put("officerPhone", "12345");
        assertThat(send("PUT", "/api/privacy/settings", "ajay.admin", bad).status()).isEqualTo(400);
        var lowYears = new HashMap<>(settings()); lowYears.put("recordYears", 2);
        assertThat(send("PUT", "/api/privacy/settings", "ajay.admin", lowYears).status()).isEqualTo(400);   // never under the IMC 3 years

        var n = ok(send("GET", "/api/privacy/notice", "ajay.admin", null)).body();
        int v = n.get("version").asInt();
        assertThat(n.get("en").asString()).contains("Grievance officer: Dr. Kavita Joshi, +919822000111, privacy@saiclinic.example")
            .contains("Data Protection Board of India").contains("within 90 days").contains("at least 3 years").contains("Cashfree payments")
            .doesNotContain("{");
        assertThat(n.get("mr").asString()).contains("गोपनीयता सूचना").contains("Dr. Kavita Joshi");
        assertThat(n.get("hi").asString()).contains("शिकायत अधिकारी");

        var left = new HashMap<>(texts(n)); left.put("hi", n.get("hi").asString() + " {officer}");
        assertThat(code(send("POST", "/api/privacy/notice", "ajay.admin", left))).isEqualTo("notice-placeholders");
        var next = ok(send("POST", "/api/privacy/notice", "omkar.owner", texts(n))).body();
        assertThat(next.get("version").asInt()).isEqualTo(v + 1);
        assertThat(next.get("publishedName").asString()).isNotBlank();

        var page = send("GET", "/api/privacy/notice/mr/page", "nina.nurse", null);       // the desk and wards can show it
        assertThat(page.status()).isEqualTo(200);
        assertThat(page.raw()).contains("lang=\"mr\"").contains("गोपनीयता सूचना").contains("Version " + (v + 1));
        assertThat(code(send("GET", "/api/privacy/notice/fr/page", "rita.reception", null))).isEqualTo("notice-language");
    }

    @Test void consentIsRecordedAtTheDeskAndWithdrawalStopsMessages() throws Exception {
        String p10 = phone10(), p = patient(p10, "mr");
        var pv = ok(send("GET", "/api/patients/" + p + "/privacy", "rita.reception", null)).body();
        assertThat(pv.get("noticeGiven").asBoolean()).isFalse();
        assertThat(consent(pv, "MESSAGES").get("state").asString()).isEqualTo("DEFAULT");   // service messages go unless withdrawn
        assertThat(consent(pv, "OFFERS").get("state").asString()).isEqualTo("NONE");

        assertThat(code(send("POST", "/api/patients/" + p + "/privacy/consent", "rita.reception",
            Map.of("noticeLang", "mr", "offers", false, "givenBy", "GUARDIAN")))).isEqualTo("given-by-name");
        pv = ok(send("POST", "/api/patients/" + p + "/privacy/consent", "rita.reception", Map.of("noticeLang", "mr", "offers", false, "givenBy", "SELF"))).body();
        assertThat(pv.get("noticeGiven").asBoolean()).isTrue();
        assertThat(consent(pv, "CARE").get("state").asString()).isEqualTo("GIVEN");
        assertThat(consent(pv, "CARE").get("noticeLang").asString()).isEqualTo("mr");
        assertThat(consent(pv, "OFFERS").get("state").asString()).isEqualTo("NONE");       // no yes, no offers

        // an offer before any yes is not sent; a service message is
        var offer = queue(p, p10, "camp.invite", Map.of("hospital", "Sai Clinic", "date", "20 Dec"));
        var token = queue(p, p10, "opd.token_issued", Map.of("hospital", "Sai Clinic", "token", "11", "doctor", "Dr. Deshmukh"));
        awaitStatus(offer, "skipped_opt_out");
        awaitAllowed(token);

        pv = ok(send("POST", "/api/patients/" + p + "/privacy/consents", "rita.reception",
            Map.of("purpose", "OFFERS", "action", "GIVEN", "noticeLang", "mr", "givenBy", "SELF"))).body();
        assertThat(consent(pv, "OFFERS").get("state").asString()).isEqualTo("GIVEN");
        awaitAllowed(queue(p, p10, "camp.invite", Map.of("hospital", "Sai Clinic", "date", "21 Dec")));

        pv = ok(send("POST", "/api/patients/" + p + "/privacy/consents", "rita.reception", Map.of("purpose", "MESSAGES", "action", "WITHDRAWN", "givenBy", "SELF"))).body();
        assertThat(consent(pv, "MESSAGES").get("state").asString()).isEqualTo("WITHDRAWN");
        awaitStatus(queue(p, p10, "opd.token_issued", Map.of("hospital", "Sai Clinic", "token", "12", "doctor", "Dr. Deshmukh")), "skipped_opt_out");

        assertThat(code(send("POST", "/api/patients/" + p + "/privacy/consents", "rita.reception",
            Map.of("purpose", "CARE", "action", "WITHDRAWN", "givenBy", "SELF")))).isEqualTo("care-consent");
        assertThat(send("POST", "/api/patients/" + p + "/privacy/consents", "nina.nurse",
            Map.of("purpose", "OFFERS", "action", "WITHDRAWN", "givenBy", "SELF")).status()).isEqualTo(403);
        assertThat(pv.get("history").size()).isEqualTo(3);                                   // the ledger keeps every step
        // the app's database role cannot rewrite the ledger
        Long n = tx.execute(st -> { jdbc.sql("SELECT set_config('app.tenant_id', ?, true)").param(TestData.TENANT_A.toString()).query(String.class).single();
            return jdbc.sql("SELECT count(*) FROM consent_event WHERE patient_id = ?").param(UUID.fromString(p)).query(Long.class).single(); });
        assertThat(n).isEqualTo(3L);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> tx.executeWithoutResult(st -> {
            jdbc.sql("SELECT set_config('app.tenant_id', ?, true)").param(TestData.TENANT_A.toString()).query(String.class).single();
            jdbc.sql("UPDATE consent_event SET action = 'GIVEN' WHERE patient_id = ?").param(UUID.fromString(p)).update(); })).rootCause().hasMessageContaining("permission denied");
    }

    UUID queue(String patient, String phone10, String template, Map<String, String> params) {
        return tx.execute(s -> notifications.send(new NotificationRequest(TestData.TENANT_A, UUID.fromString(patient), "+91" + phone10, Lang.MR, template, params,
            "privacy-" + UUID.randomUUID()))).id();
    }
    /** Not blocked by consent: delivered, or skipped only because the hospital sends to the app and she has none. */
    void awaitAllowed(UUID id) {
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            String now = tx.execute(s -> {
                jdbc.sql("SELECT set_config('app.tenant_id', ?, true)").param(TestData.TENANT_A.toString()).query(String.class).single();
                return jdbc.sql("SELECT status FROM notification_message WHERE id = ?").param(id).query(String.class).single(); });
            assertThat(now).isIn("sent", "skipped_no_app");
        });
    }
    void awaitStatus(UUID id, String status) {
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            String now = tx.execute(s -> {
                jdbc.sql("SELECT set_config('app.tenant_id', ?, true)").param(TestData.TENANT_A.toString()).query(String.class).single();
                return jdbc.sql("SELECT status FROM notification_message WHERE id = ?").param(id).query(String.class).single(); });
            assertThat(now).isEqualTo(status);
        });
    }

    @Test void requestsAreDueIn90DaysAndAnsweredOnlyAfterAnIdentityCheck() throws Exception {
        String p10 = phone10(), p = patient(p10, "en");
        var access = ok(send("POST", "/api/patients/" + p + "/privacy/requests", "rita.reception",
            Map.of("kind", "ACCESS", "details", "Wants a summary of her data", "madeBy", "SELF"))).body();
        assertThat(access.get("dueOn").asString()).isEqualTo(DAY.plusDays(90).toString());
        assertThat(access.get("daysLeft").asInt()).isEqualTo(90);
        assertThat(access.get("status").asString()).isEqualTo("OPEN");
        assertThat(send("POST", "/api/patients/" + p + "/privacy/requests", "nina.nurse",
            Map.of("kind", "ACCESS", "details", "x", "madeBy", "SELF")).status()).isEqualTo(403);
        assertThat(send("GET", "/api/privacy/requests", "rita.reception", null).status()).isEqualTo(403);
        String id = access.get("id").asString();

        clock.setIst(DAY.plusDays(91).atTime(9, 0));                                         // overdue shows as negative days
        var list = ok(send("GET", "/api/privacy/requests?openOnly=true", "ajay.admin", null)).body();
        JsonNode mine = null;
        for (var r : list) if (r.get("id").asString().equals(id)) mine = r;
        assertThat(mine).isNotNull();
        assertThat(mine.get("daysLeft").asInt()).isEqualTo(-1);
        clock.setIst(DAY.atTime(11, 0));

        assertThat(code(send("POST", "/api/privacy/requests/" + id + "/decide", "ajay.admin",
            Map.of("outcome", "DONE", "response", "Summary given at the desk")))).isEqualTo("identity-not-checked");
        var summary = send("GET", "/api/privacy/requests/" + id + "/summary", "ajay.admin", null);
        assertThat(summary.status()).isEqualTo(200);
        assertThat(summary.raw()).contains("Summary of your personal data").contains("Privacy Patient " + run).contains("+91" + p10)
            .contains("Cashfree payments").contains("Data Protection Board of India").doesNotContain("<script");
        assertThat(send("GET", "/api/privacy/requests/" + id + "/summary", "rita.reception", null).status()).isEqualTo(403);
        var done = ok(send("POST", "/api/privacy/requests/" + id + "/decide", "ajay.admin",
            Map.of("outcome", "DONE", "response", "Printed summary handed over at the desk", "identityCheck", "Aadhaar card seen"))).body();
        assertThat(done.get("status").asString()).isEqualTo("DONE");
        assertThat(done.get("identityCheck").asString()).isEqualTo("Aadhaar card seen");
        assertThat(code(send("POST", "/api/privacy/requests/" + id + "/decide", "omkar.owner",
            Map.of("outcome", "REFUSED", "response", "Changed my mind about it", "identityCheck", "x x x")))).isEqualTo("request-decided");

        var corr = ok(send("POST", "/api/patients/" + p + "/privacy/requests", "rita.reception",
            Map.of("kind", "CORRECTION", "details", "Date of birth is wrong", "madeBy", "SELF", "identityCheck", "PAN card seen"))).body();
        var refused = ok(send("POST", "/api/privacy/requests/" + corr.get("id").asString() + "/decide", "ajay.admin",
            Map.of("outcome", "REFUSED", "response", "No proof of the new date of birth was given; bring a birth certificate."))).body();
        assertThat(refused.get("status").asString()).isEqualTo("REFUSED");
    }

    @Test void erasureRemovesWhatTheLawDoesNotNeedAndKeepsTheRest() throws Exception {
        String p10 = phone10(), p = patient(p10, "hi");
        ok(send("POST", "/api/patients/" + p + "/privacy/consents", "rita.reception", Map.of("purpose", "OFFERS", "action", "GIVEN", "noticeLang", "hi", "givenBy", "SELF")));
        // the patient's own app sees the record before erasure
        String token = "p" + p10 + ".patient";
        assertThat(ok(send("GET", "/api/patient/privacy", token, null)).raw()).contains(p);
        var er = ok(send("POST", "/api/patients/" + p + "/privacy/requests", "rita.reception",
            Map.of("kind", "ERASURE", "details", "Erase my data", "madeBy", "GUARDIAN", "madeByName", "Ramesh Patil", "identityCheck", "Voter ID seen"))).body();
        var done = ok(send("POST", "/api/privacy/requests/" + er.get("id").asString() + "/decide", "omkar.owner",
            Map.of("outcome", "DONE", "response", "Contact details erased and messages stopped; medical and billing records kept as the law requires."))).body();
        assertThat(done.get("retainUntil").asString()).isEqualTo(DAY.plusYears(8).toString());   // the longer of 3 and 8 years
        var pv = ok(send("GET", "/api/patients/" + p + "/privacy", "rita.reception", null)).body();
        assertThat(pv.get("restricted").asBoolean()).isTrue();
        assertThat(consent(pv, "MESSAGES").get("state").asString()).isEqualTo("WITHDRAWN");
        assertThat(consent(pv, "OFFERS").get("state").asString()).isEqualTo("WITHDRAWN");
        var row = tx.execute(s -> { jdbc.sql("SELECT set_config('app.tenant_id', ?, true)").param(TestData.TENANT_A.toString()).query(String.class).single();
            return jdbc.sql("SELECT phone, locality, full_name, erase_after FROM patient WHERE id = ?").param(UUID.fromString(p)).query().singleRow(); });
        assertThat(row.get("phone")).isNull();
        assertThat(row.get("locality")).isNull();
        assertThat(row.get("full_name")).isEqualTo("Privacy Patient " + run);              // kept with the medical record
        assertThat(ok(send("GET", "/api/patient/privacy", token, null)).raw()).doesNotContain(p);   // app access ended
    }

    @Test void thePatientAppShowsTheNoticeAndTakesWithdrawalsAndRequests() throws Exception {
        String p10 = phone10(), p = patient(p10, "mr");
        String token = "p" + p10 + ".patient";
        var mine = ok(send("GET", "/api/patient/privacy", token, null)).body();
        JsonNode rec = null;
        for (var r : mine) if (r.get("privacy").get("patientId").asString().equals(p)) rec = r;
        assertThat(rec).isNotNull();
        assertThat(rec.get("notice").asString()).contains("गोपनीयता सूचना");                      // in her language
        assertThat(rec.get("privacy").get("officerName").asString()).isEqualTo("Dr. Kavita Joshi");

        var after = ok(send("POST", "/api/patient/privacy/" + p + "/consents", token, Map.of("purpose", "MESSAGES", "action", "WITHDRAWN"))).body();
        assertThat(consent(after.get("privacy"), "MESSAGES").get("state").asString()).isEqualTo("WITHDRAWN");
        assertThat(after.get("privacy").get("history").get(0).get("channel").asString()).isEqualTo("APP");
        assertThat(code(send("POST", "/api/patient/privacy/" + p + "/consents", token, Map.of("purpose", "CARE", "action", "WITHDRAWN")))).isEqualTo("care-consent");

        var req = ok(send("POST", "/api/patient/privacy/" + p + "/requests", token, Map.of("kind", "GRIEVANCE", "details", "I got an SMS after I stopped them"))).body();
        assertThat(req.get("channel").asString()).isEqualTo("APP");
        assertThat(req.get("identityCheck").asString()).contains("+91" + p10);
        assertThat(req.get("dueOn").asString()).isEqualTo(DAY.plusDays(90).toString());

        // another phone cannot touch her record; staff tokens are not patient tokens
        String other = "p" + phone10() + ".patient";
        assertThat(code(send("POST", "/api/patient/privacy/" + p + "/consents", other, Map.of("purpose", "OFFERS", "action", "GIVEN")))).isEqualTo("patient-not-found");
        assertThat(code(send("POST", "/api/patient/privacy/" + p + "/requests", other, Map.of("kind", "ERASURE", "details", "erase her")))).isEqualTo("patient-not-found");
        assertThat(send("GET", "/api/patient/privacy", "rita.reception", null).status()).isIn(401, 403);
        assertThat(send("GET", "/api/patients/" + p + "/privacy", token, null).status()).isIn(401, 403);
    }
}
