package in.amracare.patient;

import in.amracare.numbering.NumberSeries;
import in.amracare.shared.UserError;
import in.amracare.support.DatabaseIT;
import in.amracare.support.TestData;
import in.amracare.support.TestTokens;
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
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DEV-022 done-when: EC-01 to EC-06 pass. Real HTTP through security, idempotency and row-level security.
 * Each test uses its own names and numbers, because rows stay in the database between tests.
 */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestTokens.class)
class PatientRegistrationIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired NumberSeries numbers;
    final HttpClient http = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    static final int THIS_YEAR = LocalDate.now(ZoneId.of("Asia/Kolkata")).getYear();

    @BeforeEach void series() {
        TestData.ensureSeeded();
        for (var s : Map.of("mrn", "TA1", "mrn-temp", "TT1").entrySet()) {
            try { numbers.configure(TestData.TENANT_A, TestData.FACILITY_A, s.getKey(), s.getValue()); }
            catch (UserError e) { if (!e.code().equals("series-exists")) throw e; }
        }
    }

    // ------------------------------------------------------------ helpers

    record Res(int status, JsonNode body, String raw) {}

    Res send(String method, String path, String token, Object body, Map<String, String> headers) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Authorization", "Bearer " + token).header("Content-Type", "application/json");
        if (!method.equals("GET")) b.header("Idempotency-Key", "k-" + UUID.randomUUID());
        headers.forEach(b::header);
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
            : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        var r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        return new Res(r.statusCode(), r.body().isBlank() ? null : json.readTree(r.body()), r.body());
    }
    Res post(String path, Object body) throws Exception { return send("POST", path, "rita.reception", body, Map.of()); }
    Res get(String path) throws Exception { return send("GET", path, "rita.reception", null, Map.of()); }
    Res search(String q) throws Exception { return get("/api/patients?q=" + URLEncoder.encode(q, StandardCharsets.UTF_8)); }

    static Map<String, Object> person(String name, String sex, Integer age, String phone) {
        var m = new LinkedHashMap<String, Object>();
        m.put("fullName", name); m.put("sex", sex); m.put("ageYears", age); m.put("phone", phone);
        return m;
    }
    Res register(Map<String, Object> p) throws Exception { return post("/api/patients", p); }
    JsonNode registered(Map<String, Object> p) throws Exception {
        var r = register(p);
        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        return r.body();
    }
    static List<String> names(Res r) {
        List<String> out = new ArrayList<>();
        r.body().forEach(n -> out.add(n.get("fullName").asString()));
        return out;
    }

    // ------------------------------------------------------------ basics

    @Test void registersWithANumberFromTheBranchSeries() throws Exception {
        var p = person("Meena Kale", "FEMALE", null, "98000 11001");
        p.put("dateOfBirth", "1988-03-14"); p.put("locality", " Rajapeth "); p.put("allergies", List.of("Penicillin", " Penicillin "));
        var b = registered(p);
        assertThat(b.get("number").asString()).matches("TA1/\\d{4}/\\d{6}");
        assertThat(b.get("phone").asString()).isEqualTo("+919800011001");
        assertThat(b.get("phoneRelation").asString()).isEqualTo("SELF");
        assertThat(b.get("birthDateEstimated").asBoolean()).isFalse();
        assertThat(b.get("locality").asString()).isEqualTo("Rajapeth");
        assertThat(b.get("allergies").toString()).isEqualTo("[\"Penicillin\"]");
        assertThat(b.get("preferredLanguage").asString()).isEqualTo("mr");
        assertThat(get("/api/patients/" + b.get("id").asString()).body().get("fullName").asString()).isEqualTo("Meena Kale");
    }

    @Test void refusesBadInput() throws Exception {
        assertThat(register(person("", "MALE", 30, null)).raw()).contains("name-required");
        assertThat(register(person("Amol Wagh", "MALE", null, null)).raw()).contains("birth-required");
        assertThat(register(person("Amol Wagh", "MALE", 30, "12345")).raw()).contains("phone-invalid");
        var future = person("Amol Wagh", "MALE", null, null); future.put("dateOfBirth", "2999-01-01");
        assertThat(register(future).raw()).contains("invalid-input", "dateOfBirth");
        var noSex = person("Amol Wagh", null, 30, null);
        assertThat(register(noSex).status()).isEqualTo(400);
    }

    @Test void permissionsAndBranch() throws Exception {
        var p = person("Kiran Bobde", "MALE", 40, null);
        assertThat(send("POST", "/api/patients", "nina.nurse", p, Map.of()).status()).isEqualTo(403);       // nurses read, don't register
        assertThat(send("GET", "/api/patients?q=Bobde", "nina.nurse", null, Map.of()).status()).isEqualTo(200);
        assertThat(send("POST", "/api/patients", "pat.pharmacist", p, Map.of()).status()).isEqualTo(403);
        assertThat(send("GET", "/api/patients?q=Bobde", "sunita.patient", null, Map.of()).status()).isEqualTo(401);
        var other = send("POST", "/api/patients", "rita.reception", p, Map.of("X-Facility-Id", TestData.FACILITY_B.toString()));
        assertThat(other.status()).isEqualTo(422);
        assertThat(other.raw()).contains("branch-not-allowed");
        assertThat(send("POST", "/api/patients", "rita.reception", p, Map.of("X-Facility-Id", TestData.FACILITY_A.toString())).status()).isEqualTo(201);
    }

    // ------------------------------------------------------------ EC-01 one phone, a whole family

    @Test void ec01_familySharesOnePhone() throws Exception {
        var father = registered(person("Prakash Gulhane", "MALE", 45, "9800022001"));
        var mother = person("Vandana Gulhane", "FEMALE", 41, "+91 98000 22001"); mother.put("phoneRelation", "SPOUSE");
        var m = registered(mother);
        var child = person("Aarav Gulhane", "MALE", 9, "9800022001"); child.put("phoneRelation", "PARENT");
        // since DEV-023 a child appears in the app only through a guardian link (EC-07)
        child.put("guardian", Map.of("relatedPatientId", father.get("id").asString(), "relation", "FATHER", "guardian", true,
            "consentMethod", "SIGNED_FORM", "identityChecked", true));
        var c = registered(child);
        assertThat(Set.of(father.get("number").asString(), m.get("number").asString(), c.get("number").asString())).hasSize(3);

        var byPhone = search("9800022001");
        assertThat(names(byPhone)).containsExactlyInAnyOrder("Prakash Gulhane", "Vandana Gulhane", "Aarav Gulhane");

        // the patient app lists each of them as a profile (and the hospital they belong to)
        var me = send("GET", "/api/patient/me", "p9800022001.patient", null, Map.of());
        assertThat(me.status()).isEqualTo(200);
        List<String> profiles = new ArrayList<>();
        me.body().get("profiles").forEach(x -> {
            profiles.add(x.get("name").asString());
            assertThat(x.get("self").asBoolean()).isFalse();
            assertThat(x.get("hospital").asString()).isEqualTo("Hospital A");
        });
        assertThat(profiles).containsExactlyInAnyOrder("Prakash Gulhane", "Vandana Gulhane", "Aarav Gulhane");
    }

    @Test void ec01_patientAppSeesOnlyItsOwnNumber() throws Exception {
        registered(person("Sachin Tayde", "MALE", 50, "9800033001"));
        var me = send("GET", "/api/patient/me", "p9800033099.patient", null, Map.of());
        assertThat(me.body().get("profiles")).hasSize(1);
        assertThat(me.body().get("profiles").get(0).get("self").asBoolean()).isTrue();
    }

    // ------------------------------------------------------------ EC-02 duplicates and merging

    @Test void ec02_warnsAboutTheSamePersonInMarathiOrMisspelt() throws Exception {
        var first = registered(person("Sunanda Wankhede", "FEMALE", 52, "9800044001"));

        var dupes = post("/api/patients/duplicates", person("सुनंदा वानखडे", "FEMALE", 53, null));
        assertThat(dupes.status()).isEqualTo(200);
        assertThat(names(dupes)).containsExactly("Sunanda Wankhede");
        assertThat(dupes.body().get(0).get("reasons").toString()).contains("age-within-2-years");

        var refused = register(person("Sunanda Wankhade", "FEMALE", 51, null));
        assertThat(refused.status()).isEqualTo(422);
        assertThat(refused.raw()).contains("possible-duplicates");

        var samePhone = post("/api/patients/duplicates", person("Wankhede Sunanda", "FEMALE", 30, "9800044001"));
        assertThat(samePhone.body().get(0).get("reasons").toString()).contains("same-phone");

        // not a duplicate: different sex, or ages far apart with no shared phone
        assertThat(post("/api/patients/duplicates", person("Sunanda Wankhede", "MALE", 52, null)).body()).isEmpty();
        assertThat(post("/api/patients/duplicates", person("Sunanda Wankhede", "FEMALE", 20, null)).body()).isEmpty();

        // the receptionist checked: a different person with the same name
        var confirmed = person("सुनंदा वानखडे", "FEMALE", 53, null); confirmed.put("confirmedNew", true);
        var second = registered(confirmed);
        assertThat(second.get("id").asString()).isNotEqualTo(first.get("id").asString());
    }

    @Test void ec02_searchFindsEitherScriptAndMisspellings() throws Exception {
        registered(person("Dnyaneshwar Ingle", "MALE", 61, null));
        registered(person("ऋतुजा ठाकरे", "FEMALE", 27, null));
        assertThat(names(search("ज्ञानेश्वर इंगळे"))).contains("Dnyaneshwar Ingle");
        assertThat(names(search("Ingle Dnyaneshwar"))).contains("Dnyaneshwar Ingle");
        assertThat(names(search("ingle"))).contains("Dnyaneshwar Ingle");
        assertThat(names(search("Rutuja Thakre"))).contains("ऋतुजा ठाकरे");
        assertThat(names(search("Thakare"))).contains("ऋतुजा ठाकरे");
        assertThat(names(search("Zzyzx Qwerty"))).isEmpty();
    }

    @Test void ec02_mergeKeepsBothRecordsAndCanBeUndone() throws Exception {
        var keep = registered(person("Ganesh Gawande", "MALE", 58, "9800055001"));
        var p = person("गणेश गावंडे", "MALE", 57, null); p.put("confirmedNew", true);
        var dup = registered(p);
        String dupId = dup.get("id").asString(), keepId = keep.get("id").asString();

        var asReception = send("POST", "/api/patients/" + dupId + "/merge", "rita.reception", Map.of("intoId", keepId, "reason", "same person"), Map.of());
        assertThat(asReception.status()).isEqualTo(403);

        var merged = send("POST", "/api/patients/" + dupId + "/merge", "ajay.admin", Map.of("intoId", keepId, "reason", "same person, Marathi spelling"), Map.of());
        assertThat(merged.status()).as(merged.raw()).isEqualTo(200);
        assertThat(merged.body().get("mergedIntoId").asString()).isEqualTo(keepId);
        assertThat(names(search("Gawande"))).containsOnlyOnce("Ganesh Gawande").doesNotContain("गणेश गावंडे");
        assertThat(get("/api/patients/" + dupId).body().get("number").asString()).isEqualTo(dup.get("number").asString()); // still there

        var self = send("POST", "/api/patients/" + keepId + "/merge", "ajay.admin", Map.of("intoId", keepId, "reason", "x"), Map.of());
        assertThat(self.raw()).contains("merge-into-itself");

        var undone = send("POST", "/api/patients/" + dupId + "/unmerge", "ajay.admin", Map.of("reason", "they are brothers"), Map.of());
        assertThat(undone.status()).isEqualTo(200);
        assertThat(undone.body().get("mergedIntoId").isNull()).isTrue();
        assertThat(names(search("Gawande"))).contains("Ganesh Gawande", "गणेश गावंडे");

        assertThat(auditActions(dupId)).contains("patient.registered", "patient.merged", "patient.unmerged");
    }

    // ------------------------------------------------------------ EC-03 no phone

    @Test void ec03_noPhoneIsFine() throws Exception {
        var b = registered(person("Shantabai Dhote", "FEMALE", 78, null));
        assertThat(b.get("phone").isNull()).isTrue();
        assertThat(b.get("phoneRelation").isNull()).isTrue();
        var guardian = person("Bhimrao Dhote", "MALE", 82, "9800066001"); guardian.put("phoneRelation", "CHILD");
        assertThat(registered(guardian).get("phoneRelation").asString()).isEqualTo("CHILD");
    }

    // ------------------------------------------------------------ EC-04 unknown emergency patient

    @Test void ec04_unknownPatientGetsATemporaryNumberAndIsIdentifiedLater() throws Exception {
        var u = new LinkedHashMap<String, Object>(Map.of("sex", "MALE", "ageYears", 40, "unknown", true, "phone", "9800077001"));
        var b = registered(u);
        assertThat(b.get("fullName").asString()).isEqualTo("Unknown male, about 40");
        assertThat(b.get("number").asString()).startsWith("TT1/");
        assertThat(b.get("unknown").asBoolean()).isTrue();
        assertThat(b.get("phone").isNull()).isTrue();             // nothing taken from the form for an unknown patient
        assertThat(b.get("birthDateEstimated").asBoolean()).isTrue();

        var noAge = new LinkedHashMap<String, Object>(Map.of("sex", "FEMALE", "unknown", true));
        assertThat(register(noAge).raw()).contains("age-required");

        // a second unknown man of the same age is not flagged as a duplicate
        registered(new LinkedHashMap<>(Map.of("sex", "MALE", "ageYears", 40, "unknown", true)));

        String id = b.get("id").asString();
        var update = new LinkedHashMap<String, Object>(Map.of("fullName", "Ramesh Ingole", "sex", "MALE", "ageYears", 42,
            "phone", "9800077002", "preferredLanguage", "mr", "version", b.get("version").asInt()));
        var named = send("PUT", "/api/patients/" + id, "rita.reception", update, Map.of());
        assertThat(named.status()).as(named.raw()).isEqualTo(200);
        assertThat(named.body().get("fullName").asString()).isEqualTo("Ramesh Ingole");
        assertThat(named.body().get("unknown").asBoolean()).isFalse();
        assertThat(named.body().get("number").asString()).isEqualTo(b.get("number").asString());

        var stale = send("PUT", "/api/patients/" + id, "rita.reception", update, Map.of());   // same old version
        assertThat(stale.raw()).contains("changed-by-someone-else");
        assertThat(auditActions(id)).contains("patient.identified");
    }

    // ------------------------------------------------------------ EC-05 only the age is known

    @Test void ec05_ageOnlyIsStoredAsAnEstimatedBirthYear() throws Exception {
        var b = registered(person("Laxmibai Mohod", "FEMALE", 70, null));
        assertThat(b.get("birthDate").asString()).isEqualTo((THIS_YEAR - 70) + "-01-01");
        assertThat(b.get("birthDateEstimated").asBoolean()).isTrue();
        assertThat(b.get("ageYears").asInt()).isEqualTo(70);
        var row = search("Laxmibai Mohod").body().get(0);
        assertThat(row.get("ageEstimated").asBoolean()).isTrue();
    }

    // ------------------------------------------------------------ EC-06 newborn before naming

    @Test void ec06_newbornIsBabyOfTheMotherAndNamedLater() throws Exception {
        var mother = registered(person("Pallavi Charpe", "FEMALE", 26, "9800088001"));
        var baby = new LinkedHashMap<String, Object>(Map.of("sex", "FEMALE", "newbornOfId", mother.get("id").asString()));
        var b = registered(baby);
        assertThat(b.get("fullName").asString()).isEqualTo("Baby of Pallavi Charpe");
        assertThat(b.get("phone").asString()).isEqualTo("+919800088001");
        assertThat(b.get("phoneRelation").asString()).isEqualTo("PARENT");
        assertThat(b.get("newbornOfId").asString()).isEqualTo(mother.get("id").asString());
        assertThat(b.get("ageYears").asInt()).isZero();
        assertThat(b.get("birthDateEstimated").asBoolean()).isFalse();

        var bad = new LinkedHashMap<String, Object>(Map.of("sex", "MALE", "newbornOfId", UUID.randomUUID().toString()));
        assertThat(register(bad).raw()).contains("mother-not-found");

        var named = send("PUT", "/api/patients/" + b.get("id").asString(), "rita.reception", Map.of("fullName", "Anvi Charpe",
            "sex", "FEMALE", "dateOfBirth", b.get("birthDate").asString(), "phone", "9800088001", "phoneRelation", "PARENT",
            "preferredLanguage", "mr", "version", b.get("version").asInt()), Map.of());
        assertThat(named.status()).as(named.raw()).isEqualTo(200);
        assertThat(names(search("9800088001"))).contains("Pallavi Charpe", "Anvi Charpe");
    }

    // ------------------------------------------------------------ isolation

    @Test void anotherHospitalCannotSeeThePatients() throws Exception {
        registered(person("Yogita Bhende", "FEMALE", 33, "9800099001"));
        String q = "SELECT count(*) FROM patient WHERE full_name = 'Yogita Bhende'";
        assertThat(asApp(TestData.TENANT_A).sql(q).query(Integer.class).single()).isEqualTo(1);
        assertThat(asApp(TestData.TENANT_B).sql(q).query(Integer.class).single()).isZero();
    }

    /** One connection as the app role, scoped to a hospital the way TenantScope does it. */
    static JdbcClient asApp(UUID tenant) {
        var ds = new SingleConnectionDataSource(DatabaseIT.jdbcUrl(), "amracare_app", "amracare", true);
        var c = JdbcClient.create(ds);
        c.sql("SELECT set_config('app.tenant_id', ?, false)").param(tenant.toString()).query(String.class).single();
        return c;
    }

    List<String> auditActions(String id) {
        return asApp(TestData.TENANT_A).sql("SELECT action FROM audit_event WHERE entity_id = ?::uuid ORDER BY 1")
            .param(id).query(String.class).list();
    }
}
