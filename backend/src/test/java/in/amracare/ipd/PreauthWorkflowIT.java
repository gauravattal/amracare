package in.amracare.ipd;

import in.amracare.documents.DischargeSheet;
import in.amracare.documents.DocumentTemplate;
import in.amracare.documents.Documents;
import in.amracare.documents.RenderedDocument;
import in.amracare.notification.NotificationRequest;
import in.amracare.notification.Notifications;
import in.amracare.shared.Lang;
import in.amracare.support.DatabaseIT;
import in.amracare.support.TestClock;
import in.amracare.support.TestData;
import in.amracare.support.TestTokens;
import in.amracare.tenancy.TenantScope;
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
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.doAnswer;

/** DEV-071 done-when: EC-46 passes (handbook 9aw): approved for less than the estimate, the bill so far shows the payer's part and the patient's, an enhancement when needed. */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class PreauthWorkflowIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired TestClock.Settable clock;
    @Autowired BedChargeJob job;
    @Autowired in.amracare.numbering.NumberSeries numbers;
    @MockitoSpyBean Documents documents;
    final HttpClient http = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    static final String A = TestData.FACILITY_A.toString();
    final String run = UUID.randomUUID().toString().substring(0, 6).toUpperCase(Locale.ROOT);
    static JdbcClient app;
    static int n;

    @BeforeEach void setUp() throws Exception {
        TestData.ensureSeeded();
        for (var s : Map.of("mrn", "TA1", "mrn-temp", "TT1").entrySet()) {
            try { numbers.configure(TestData.TENANT_A, TestData.FACILITY_A, s.getKey(), s.getValue()); }
            catch (in.amracare.shared.UserError e) { if (!e.code().equals("series-exists")) throw e; }
        }
        if (app == null) app = JdbcClient.create(new SingleConnectionDataSource(DatabaseIT.jdbcUrl(), "amracare_app", "amracare", true));
        app.sql("SELECT set_config('app.tenant_id', ?, false)").param(TestData.TENANT_A.toString()).query(String.class).single();
        clock.setIst(LocalDateTime.of(2027, 10, 1, 9, 0));
        int v = ok(send("GET", "/api/ipd-settings", "ajay.admin", null)).body().get("version").asInt();
        ok(send("PUT", "/api/ipd-settings", "ajay.admin", Map.of("bedDayRule", "CALENDAR_DAY", "minStayHours", 6, "version", v)));
        doAnswer(i -> new RenderedDocument("%PDF-1.7 stand-in".getBytes(StandardCharsets.US_ASCII), "discharge", i.getArgument(1), ((Lang) i.getArgument(2)).code(), "x"))
            .when(documents).render(eq(DocumentTemplate.DISCHARGE), anyInt(), any(Lang.class), any(DischargeSheet.class));
    }
    @AfterEach void tearDown() { clock.reset(); }

    record Res(int status, JsonNode body, String raw) {}
    Res send(String method, String path, String token, Object body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "application/json")
            .header("Authorization", "Bearer " + token).header("X-Facility-Id", A);
        if (!method.equals("GET")) b.header("Idempotency-Key", "k-" + UUID.randomUUID());
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        var r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        JsonNode node = r.headers().firstValue("Content-Type").orElse("").contains("json") && !r.body().isBlank() ? json.readTree(r.body()) : null;
        return new Res(r.statusCode(), node, r.body());
    }
    Res ok(Res r) { assertThat(r.status()).as(r.raw()).isBetween(200, 204); return r; }
    static String id(JsonNode x) { return x.get("id").asString(); }

    record Stay(String admission, String patient, String cls) {}
    Stay admit(String name) throws Exception {
        String item = id(ok(send("POST", "/api/charge-items", "ajay.admin", Map.of("code", "FB" + run + (++n), "name", "Final bed " + run + n, "kind", "ROOM", "price", "1500", "taxCategory", "EXEMPT"))).body());
        String cls = id(ok(send("POST", "/api/bed-classes", "ajay.admin", Map.of("name", "Fin " + run + n, "chargeItemId", item))).body());
        String w = id(ok(send("POST", "/api/wards", "ajay.admin", Map.of("name", "Final ward " + run + n, "kind", "GENERAL"))).body());
        String bed = id(ok(send("POST", "/api/wards/" + w + "/beds", "ajay.admin", Map.of("bedClassId", cls, "codes", List.of("F1")))).body().get("beds").get(0));
        String doc = id(ok(send("POST", "/api/doctors", "ajay.admin", Map.of("fullName", "Dr. Final " + run + n, "specialty", "General Medicine"))).body());
        String p = id(ok(send("POST", "/api/patients", "rita.reception", Map.of("fullName", name + " " + run, "sex", "FEMALE", "ageYears", 52,
            "phone", "98079" + String.format("%05d", (System.nanoTime() / 1000 + n) % 100000), "confirmedNew", true))).body());
        String adm = id(ok(send("POST", "/api/admissions", "rita.reception", Map.of("patientId", p, "bedId", bed, "doctorId", doc, "reason", "Fever"))).body());
        return new Stay(adm, p, cls);
    }
    void discharge(String adm, String at) throws Exception {
        var body = Map.<String, Object>of("diagnosis", "Dengue fever", "courseInHospital", "IV fluids, platelets watched", "conditionAtDischarge", "Stable",
            "advice", "Rest, fluids, review in a week");
        ok(send("POST", "/api/admissions/" + adm + "/discharge/sign", "dev.doctor", Map.of("type", "NORMAL", "body", body, "dischargedAt", at, "version", 0)));
    }
    /** DEV-071: tick every paper and send the request, so an answer can be recorded. */
    void ready(String adm, String amount) throws Exception {
        var pa = ok(send("GET", "/api/admissions/" + adm + "/preauth", "bina.billing", null)).body();
        for (var d : pa.get("documents"))
            if (!d.get("received").asBoolean()) ok(send("POST", "/api/admissions/" + adm + "/preauth/documents/" + id(d), "bina.billing", Map.of("received", true)));
        ok(send("POST", "/api/admissions/" + adm + "/preauth/requests", "bina.billing", Map.of("requestedRupees", amount)));
    }
    JsonNode fb(String adm) throws Exception { return ok(send("GET", "/api/admissions/" + adm + "/final-bill", "bina.billing", null)).body(); }
    String payer(String name) throws Exception { return id(ok(send("POST", "/api/payers", "bina.billing", Map.of("name", name + " " + run, "kind", "INSURER"))).body()); }

    JsonNode bill(String adm) throws Exception { return ok(send("GET", "/api/admissions/" + adm + "/running-bill", "bina.billing", null)).body(); }
    JsonNode pa(String adm) throws Exception { return ok(send("GET", "/api/admissions/" + adm + "/preauth", "bina.billing", null)).body(); }
    Res post(String adm, String path, Object body) throws Exception { return send("POST", "/api/admissions/" + adm + "/preauth" + path, "bina.billing", body); }

    @Test void approvedForLessThanTheEstimateTheBillShowsBothSharesAndAnEnhancementFollows() throws Exception {
        // the hospital's checklist: the standard papers until it adds its own; then a paper for one payer
        String star = payer("Star Health");
        var list = ok(send("GET", "/api/preauth-checklist", "bina.billing", null)).body();
        assertThat(list).hasSize(in.amracare.claims.Preauths.STANDARD_PAPERS.size());
        assertThat(send("GET", "/api/preauth-checklist", "rita.reception", null).status()).isEqualTo(403);
        list = ok(send("POST", "/api/preauth-checklist", "bina.billing", Map.of("payerId", star, "name", "Star Health claim form", "required", true))).body();
        assertThat(list).hasSize(in.amracare.claims.Preauths.STANDARD_PAPERS.size() + 1);
        assertThat(send("POST", "/api/preauth-checklist", "bina.billing", Map.of("name", "cost estimate", "required", true)).raw()).contains("document-exists");

        Stay s = admit("Kiran Wagh");
        ok(send("POST", "/api/patients/" + s.patient() + "/advances/cash", "bina.billing", Map.of("amount", "1000")));
        var p = ok(post(s.admission(), "", Map.of("payerId", star, "policyNumber", "SH-" + run))).body();
        assertThat(p.get("status").asString()).isEqualTo("PREPARING");
        assertThat(p.get("documents")).hasSize(in.amracare.claims.Preauths.STANDARD_PAPERS.size() + 1);
        assertThat(p.get("documents").findValuesAsString("name")).contains("Star Health claim form", "Cost estimate");
        int required = p.get("missingRequired").asInt();
        assertThat(required).isEqualTo(6);
        // no request before the papers are ready; no answer before a request
        assertThat(post(s.admission(), "/requests", Map.of("requestedRupees", "6000")).raw()).contains("documents-missing").contains("Cost estimate");
        assertThat(post(s.admission(), "/decisions", Map.of("status", "APPROVED", "approvedRupees", "3300", "reference", "AL-1")).raw()).contains("no-request-waiting");
        assertThat(post(s.admission(), "/documents/" + id(p.get("documents").get(0)), Map.of("received", true)).status()).isEqualTo(200);
        assertThat(send("POST", "/api/admissions/" + s.admission() + "/preauth/documents/" + id(p.get("documents").get(1)), "rita.reception", Map.of("received", true)).status())
            .isEqualTo(403);
        for (var d : p.get("documents")) ok(post(s.admission(), "/documents/" + id(d), Map.of("received", true, "note", "Copy kept")));
        // the payer asks for one more paper
        p = ok(post(s.admission(), "/documents", Map.of("name", "Ultrasound report"))).body();
        assertThat(p.get("missingRequired").asInt()).isEqualTo(1);
        assertThat(post(s.admission(), "/documents", Map.of("name", "ultrasound REPORT")).raw()).contains("document-exists");
        String usg = p.get("documents").get(p.get("documents").size() - 1).get("id").asString();
        p = ok(post(s.admission(), "/documents/" + usg, Map.of("received", true))).body();
        assertThat(p.get("missingRequired").asInt()).isZero();

        // the estimate goes; the payer approves less than asked (EC-46)
        p = ok(post(s.admission(), "/requests", Map.of("requestedRupees", "6000", "reference", "PA-" + run))).body();
        assertThat(p.get("status").asString()).isEqualTo("WAITING");
        assertThat(p.get("requests").get(0).get("kind").asString()).isEqualTo("INITIAL");
        assertThat(post(s.admission(), "/requests", Map.of("requestedRupees", "7000")).raw()).contains("preauth-waiting-answer");
        var b = bill(s.admission());
        assertThat(b.get("cover").get("status").asString()).isEqualTo("WAITING");
        assertThat(b.get("cover").get("covered").asString()).isEqualTo("0.00");        // nothing covered until approved
        p = ok(post(s.admission(), "/decisions", Map.of("status", "APPROVED", "approvedRupees", "3300", "reference", "AL-1"))).body();
        assertThat(p.get("status").asString()).isEqualTo("PARTLY_APPROVED");
        assertThat(p.get("requested").asString()).isEqualTo("6000.00");
        assertThat(p.get("approved").asString()).isEqualTo("3300.00");

        // the bill so far: covered vs the patient's share; the deposit is measured against the patient's share
        b = bill(s.admission());
        assertThat(b.get("total").asString()).isEqualTo("1500.00");
        assertThat(b.get("cover").get("covered").asString()).isEqualTo("1500.00");
        assertThat(b.get("cover").get("patientShare").asString()).isEqualTo("0.00");
        assertThat(b.get("left").asString()).isEqualTo("1000.00");
        assertThat(b.get("cover").get("nearLimit").asBoolean()).isFalse();
        clock.setIst(LocalDateTime.of(2027, 10, 2, 0, 5)); job.runFor(TestData.TENANT_A);
        b = bill(s.admission());
        assertThat(b.get("total").asString()).isEqualTo("3000.00");
        assertThat(b.get("cover").get("nearLimit").asBoolean()).isTrue();                 // 90% of the approval: time to ask
        assertThat(b.get("cover").get("overLimit").asBoolean()).isFalse();
        clock.setIst(LocalDateTime.of(2027, 10, 3, 0, 5)); job.runFor(TestData.TENANT_A);
        b = bill(s.admission());
        assertThat(b.get("total").asString()).isEqualTo("4500.00");
        assertThat(b.get("cover").get("covered").asString()).isEqualTo("3300.00");
        assertThat(b.get("cover").get("patientShare").asString()).isEqualTo("1200.00");
        assertThat(b.get("cover").get("overLimit").asBoolean()).isTrue();
        assertThat(b.get("left").asString()).isEqualTo("-200.00");
        assertThat(b.get("toPay").asString()).isEqualTo("200.00");

        // the enhancement: a new total above the approval; while it waits the approval still counts
        assertThat(post(s.admission(), "/requests", Map.of("requestedRupees", "3300")).raw()).contains("enhancement-not-more");
        p = ok(post(s.admission(), "/requests", Map.of("requestedRupees", "8000", "note", "Stay extended by three days"))).body();
        assertThat(p.get("requests").get(1).get("kind").asString()).isEqualTo("ENHANCEMENT");
        b = bill(s.admission());
        assertThat(b.get("cover").get("status").asString()).isEqualTo("WAITING");
        assertThat(b.get("cover").get("covered").asString()).isEqualTo("3300.00");
        p = ok(post(s.admission(), "/decisions", Map.of("status", "APPROVED", "approvedRupees", "8000", "reference", "AL-2"))).body();
        assertThat(p.get("status").asString()).isEqualTo("APPROVED");
        b = bill(s.admission());
        assertThat(b.get("cover").get("covered").asString()).isEqualTo("4500.00");
        assertThat(b.get("cover").get("patientShare").asString()).isEqualTo("0.00");
        assertThat(b.get("cover").get("overLimit").asBoolean()).isFalse();
        // requests are insert-only
        assertThat(catchThrowable(() -> app.sql("UPDATE preauth_request SET requested_paise = 100").update())).isNotNull();
        assertThat(catchThrowable(() -> app.sql("DELETE FROM preauth_request").update())).isNotNull();
    }

    @Test void aRejectionCanBeReconsidered() throws Exception {
        String mjp = payer("MJPJAY");
        Stay s = admit("Ramesh Tayde");
        var p = ok(post(s.admission(), "", Map.of("payerId", mjp, "policyNumber", "MJ-" + run))).body();
        for (var d : p.get("documents")) ok(post(s.admission(), "/documents/" + id(d), Map.of("received", true)));
        ok(post(s.admission(), "/requests", Map.of("requestedRupees", "20000")));
        p = ok(post(s.admission(), "/decisions", Map.of("status", "REJECTED", "approvedRupees", "0", "reference", "RJ-1", "note", "Package code missing"))).body();
        assertThat(p.get("status").asString()).isEqualTo("REJECTED");
        assertThat(bill(s.admission()).get("cover").get("covered").asString()).isEqualTo("0.00");
        p = ok(post(s.admission(), "/requests", Map.of("requestedRupees", "20000", "note", "Package code added"))).body();
        assertThat(p.get("requests").get(1).get("kind").asString()).isEqualTo("RECONSIDERATION");
        p = ok(post(s.admission(), "/decisions", Map.of("status", "APPROVED", "approvedRupees", "20000", "reference", "AL-9"))).body();
        assertThat(p.get("status").asString()).isEqualTo("APPROVED");
    }
}
