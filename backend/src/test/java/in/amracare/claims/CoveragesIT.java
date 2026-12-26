package in.amracare.claims;

import in.amracare.notification.NotificationRequest;
import in.amracare.notification.Notifications;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.*;
import java.time.LocalDateTime;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/** DEV-070 done-when: coverage is shown at registration and admission (handbook 9av). */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class CoveragesIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired TestClock.Settable clock;
    @Autowired in.amracare.numbering.NumberSeries numbers;
    final HttpClient http = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    static final String A = TestData.FACILITY_A.toString();
    final String run = UUID.randomUUID().toString().substring(0, 6).toUpperCase(Locale.ROOT);
    static JdbcClient app;
    static int n;

    @BeforeEach void setUp() {
        TestData.ensureSeeded();
        for (var s : Map.of("mrn", "TA1", "mrn-temp", "TT1").entrySet()) {
            try { numbers.configure(TestData.TENANT_A, TestData.FACILITY_A, s.getKey(), s.getValue()); }
            catch (in.amracare.shared.UserError e) { if (!e.code().equals("series-exists")) throw e; }
        }
        if (app == null) app = JdbcClient.create(new SingleConnectionDataSource(DatabaseIT.jdbcUrl(), "amracare_app", "amracare", true));
        app.sql("SELECT set_config('app.tenant_id', ?, false)").param(TestData.TENANT_A.toString()).query(String.class).single();
        clock.setIst(LocalDateTime.of(2027, 11, 10, 10, 0));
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
    String patient(String name) throws Exception {
        return id(ok(send("POST", "/api/patients", "rita.reception", Map.of("fullName", name + " " + run, "sex", "MALE", "ageYears", 46,
            "phone", "98078" + String.format("%05d", (System.nanoTime() / 1000 + ++n) % 100000), "confirmedNew", true))).body());
    }
    Map<String, Object> cover(String payer, Object... more) {
        var m = new java.util.HashMap<String, Object>(Map.of("payerId", payer, "memberNumber", "M-" + run + "-" + (++n), "relation", "SELF"));
        for (int i = 0; i < more.length; i += 2) m.put((String) more[i], more[i + 1]);
        return m;
    }

    @Test void coverageIsKeptOnThePatientAndShownAtRegistrationAndAdmission() throws Exception {
        String star = id(ok(send("POST", "/api/payers", "bina.billing", Map.of("name", "Star " + run, "kind", "INSURER"))).body());
        String mjp = id(ok(send("POST", "/api/payers", "bina.billing", Map.of("name", "MJPJAY " + run, "kind", "SCHEME"))).body());
        assertThat(send("POST", "/api/payers/" + star + "/plans", "rita.reception", Map.of("name", "Comprehensive")).status()).isEqualTo(403);
        var plan = ok(send("POST", "/api/payers/" + star + "/plans", "bina.billing", Map.of("name", "Comprehensive", "roomRentLimitRupees", "3000", "copayPercent", 10))).body();
        assertThat(plan.get("roomRentLimit").asString()).isEqualTo("3000.00");
        assertThat(send("POST", "/api/payers/" + star + "/plans", "bina.billing", Map.of("name", "comprehensive")).raw()).contains("plan-exists");
        String mjpPlan = id(ok(send("POST", "/api/payers/" + mjp + "/plans", "bina.billing", Map.of("name", "General"))).body());
        // the desk sees the payers and plans to choose from
        assertThat(ok(send("GET", "/api/payers", "rita.reception", null)).body().findValuesAsString("name")).contains("Star " + run);
        assertThat(ok(send("GET", "/api/payers/" + star + "/plans", "rita.reception", null)).body()).hasSize(1);

        String p = patient("Vinod Kale");
        String base = "/api/patients/" + p + "/coverage";
        // at registration the desk adds the patient's covers
        var c1 = ok(send("POST", base, "rita.reception", cover(star, "planId", id(plan), "validFrom", "2027-04-01", "validTo", "2028-03-31",
            "sumInsuredRupees", "500000", "holderName", "ignored for SELF"))).body();
        assertThat(c1.get("state").asString()).isEqualTo("CURRENT");
        assertThat(c1.get("planName").asString()).isEqualTo("Comprehensive");
        assertThat(c1.get("copayPercent").asInt()).isEqualTo(10);
        assertThat(c1.get("sumInsured").asString()).isEqualTo("500000.00");
        assertThat(c1.hasNonNull("holderName")).isFalse();
        assertThat(send("POST", base, "rita.reception", Map.of("payerId", star, "memberNumber", c1.get("memberNumber").asString().toLowerCase(Locale.ROOT), "relation", "SELF")).raw())
            .contains("coverage-exists");
        assertThat(send("POST", base, "rita.reception", cover(mjp, "relation", "SPOUSE")).raw()).contains("holder-needed");
        assertThat(send("POST", base, "rita.reception", cover(star, "planId", mjpPlan)).raw()).contains("plan-not-payers");
        assertThat(send("POST", base, "rita.reception", cover(star, "validFrom", "2027-05-01", "validTo", "2027-04-01")).raw()).contains("bad-dates");
        assertThat(send("POST", base, "nina.nurse", cover(star)).status()).isEqualTo(403);
        var c2 = ok(send("POST", base, "rita.reception", cover(mjp, "planId", mjpPlan, "relation", "SPOUSE", "holderName", "Sunita Kale"))).body();
        var old = ok(send("POST", base, "rita.reception", cover(star, "validTo", "2027-03-31"))).body();
        assertThat(old.get("state").asString()).isEqualTo("EXPIRED");
        var later = ok(send("POST", base, "rita.reception", cover(star, "validFrom", "2027-12-01"))).body();
        assertThat(later.get("state").asString()).isEqualTo("NOT_YET");

        // anyone who may see the patient sees the covers
        var list = ok(send("GET", base, "nina.nurse", null)).body();
        assertThat(list).hasSize(4);
        // a cover is ended, never edited; ended covers show only when asked for
        var ended = ok(send("POST", base + "/" + id(old) + "/end", "rita.reception", Map.of("reason", "Policy lapsed"))).body();
        assertThat(ended.get("state").asString()).isEqualTo("ENDED");
        assertThat(send("POST", base + "/" + id(old) + "/end", "rita.reception", Map.of("reason", "Again")).raw()).contains("coverage-not-found");
        assertThat(ok(send("GET", base, "rita.reception", null)).body()).hasSize(3);
        assertThat(ok(send("GET", base + "?all=true", "rita.reception", null)).body()).hasSize(4);
        assertThat(catchThrowable(() -> app.sql("UPDATE patient_coverage SET ended_reason = 'changed' WHERE id = ?::uuid").param(id(old)).update())).isNotNull();
        assertThat(catchThrowable(() -> app.sql("UPDATE patient_coverage SET member_number = 'X' WHERE id = ?::uuid").param(id(c1)).update())).isNotNull();
        assertThat(catchThrowable(() -> app.sql("DELETE FROM patient_coverage WHERE id = ?::uuid").param(id(c1)).update())).isNotNull();

        // a merged record's covers show on the record it was merged into
        String dup = patient("Vinod R Kale");
        ok(send("POST", "/api/patients/" + dup + "/coverage", "rita.reception", cover(mjp, "memberNumber", "DUP-" + run)));
        ok(send("POST", "/api/patients/" + dup + "/merge", "ajay.admin", Map.of("intoId", p, "reason", "Same man, registered twice")));
        assertThat(ok(send("GET", base, "rita.reception", null)).body().findValuesAsString("memberNumber")).contains("DUP-" + run);
        assertThat(send("POST", "/api/patients/" + dup + "/coverage", "rita.reception", cover(mjp)).raw()).contains("patient-merged");

        // at admission: the pre-authorisation starts from a current cover; an expired or another patient's cover is refused
        String item = id(ok(send("POST", "/api/charge-items", "ajay.admin", Map.of("code", "CV" + run, "name", "Cover bed " + run, "kind", "ROOM", "price", "1000", "taxCategory", "EXEMPT"))).body());
        String cls = id(ok(send("POST", "/api/bed-classes", "ajay.admin", Map.of("name", "Cov " + run, "chargeItemId", item))).body());
        String w = id(ok(send("POST", "/api/wards", "ajay.admin", Map.of("name", "Cover ward " + run, "kind", "GENERAL"))).body());
        String bed = id(ok(send("POST", "/api/wards/" + w + "/beds", "ajay.admin", Map.of("bedClassId", cls, "codes", List.of("C1")))).body().get("beds").get(0));
        String doc = id(ok(send("POST", "/api/doctors", "ajay.admin", Map.of("fullName", "Dr. Cover " + run, "specialty", "General Medicine"))).body());
        String adm = id(ok(send("POST", "/api/admissions", "rita.reception", Map.of("patientId", p, "bedId", bed, "doctorId", doc, "reason", "Chest pain"))).body());
        String other = patient("Someone Else");
        String otherCover = id(ok(send("POST", "/api/patients/" + other + "/coverage", "rita.reception", cover(star))).body());
        String pa = "/api/admissions/" + adm + "/preauth";
        assertThat(send("POST", pa, "bina.billing", Map.of()).raw()).contains("preauth-needs-payer");
        assertThat(send("POST", pa, "bina.billing", Map.of("coverageId", id(later))).raw()).contains("coverage-not-usable");
        assertThat(send("POST", pa, "bina.billing", Map.of("coverageId", otherCover)).raw()).contains("coverage-not-usable");
        var started = ok(send("POST", pa, "bina.billing", Map.of("coverageId", id(c2)))).body();
        assertThat(started.get("payer").get("name").asString()).isEqualTo("MJPJAY " + run);
        assertThat(started.get("policyNumber").asString()).isEqualTo(c2.get("memberNumber").asString());
        assertThat(app.sql("SELECT coverage_id::text FROM preauth WHERE admission_id = ?::uuid").param(adm).query(String.class).single()).isEqualTo(id(c2));
    }
}
