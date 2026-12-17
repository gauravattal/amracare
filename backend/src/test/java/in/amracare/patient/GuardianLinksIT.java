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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.*;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DEV-023 done-when: EC-07 passes; proxy access limited to linked people. Real HTTP, real database.
 * Each test uses its own phone numbers (+9198001xxxxx) and names, because rows stay between tests.
 */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestTokens.class)
class GuardianLinksIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired NumberSeries numbers;
    @Autowired PatientLinks links;
    final HttpClient http = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Kolkata"));

    @BeforeEach void series() {
        TestData.ensureSeeded();
        for (var s : Map.of("mrn", "TA1", "mrn-temp", "TT1").entrySet()) {
            try { numbers.configure(TestData.TENANT_A, TestData.FACILITY_A, s.getKey(), s.getValue()); }
            catch (UserError e) { if (!e.code().equals("series-exists")) throw e; }
        }
    }

    // ------------------------------------------------------------ helpers

    record Res(int status, JsonNode body, String raw) {}

    Res send(String method, String path, String token, Object body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Authorization", "Bearer " + token).header("Content-Type", "application/json");
        if (!method.equals("GET")) b.header("Idempotency-Key", "k-" + UUID.randomUUID());
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        var r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        return new Res(r.statusCode(), r.body().isBlank() ? null : json.readTree(r.body()), r.body());
    }
    Res post(String path, Object body) throws Exception { return send("POST", path, "rita.reception", body); }
    Res get(String path) throws Exception { return send("GET", path, "rita.reception", null); }

    JsonNode patient(Map<String, Object> fields) throws Exception {
        var m = new LinkedHashMap<String, Object>(fields);
        m.putIfAbsent("confirmedNew", true);
        var r = post("/api/patients", m);
        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        return r.body();
    }
    JsonNode adult(String name, String sex, String phone) throws Exception {
        return patient(new LinkedHashMap<>(Map.of("fullName", name, "sex", sex, "ageYears", 40, "phone", phone)));
    }
    JsonNode child(String name, String phone, int years) throws Exception {
        var m = new LinkedHashMap<String, Object>(Map.of("fullName", name, "sex", "FEMALE",
            "dateOfBirth", TODAY.minusYears(years).toString()));
        if (phone != null) { m.put("phone", phone); m.put("phoneRelation", "PARENT"); }
        return patient(m);
    }
    static String id(JsonNode n) { return n.get("id").asString(); }

    Res link(JsonNode patient, Map<String, Object> link) throws Exception { return post("/api/patients/" + id(patient) + "/links", link); }

    /** The names the patient app lists for a phone, with how each is reached. */
    Map<String, String> app(String phone) throws Exception {
        var me = send("GET", "/api/patient/me", "p" + phone + ".patient", null);
        assertThat(me.status()).as(me.raw()).isEqualTo(200);
        var out = new TreeMap<String, String>();
        me.body().get("profiles").forEach(p -> {
            if (!p.get("self").asBoolean()) out.put(p.get("name").asString(), p.get("access").asString());
        });
        return out;
    }

    // ------------------------------------------------------------ EC-07

    @Test void childNeedsAGuardianAndTheSharedPhoneIsNotEnough() throws Exception {
        var mother = adult("Rekha Bhuyar", "FEMALE", "9800100001");
        var kid = child("Siya Bhuyar", "9800100001", 7);
        assertThat(kid.get("minor").asBoolean()).isTrue();
        assertThat(kid.get("needsGuardian").asBoolean()).isTrue();
        assertThat(kid.get("guardianMissing").asBoolean()).isTrue();
        assertThat(get("/api/patients?q=9800100001").raw()).contains("\"guardianMissing\":true");

        // EC-07: the child's record carries the mother's phone, but without a guardian link the app does not show it.
        assertThat(app("9800100001")).containsExactly(Map.entry("Rekha Bhuyar", "SELF"));

        var l = link(kid, Map.of("relatedPatientId", id(mother), "relation", "MOTHER", "guardian", true));
        assertThat(l.status()).as(l.raw()).isEqualTo(201);
        assertThat(l.body().get("phone").asString()).isEqualTo("+919800100001");      // taken from her record
        assertThat(l.body().get("appAccess").asBoolean()).isFalse();                    // no consent yet
        assertThat(app("9800100001")).doesNotContainKey("Siya Bhuyar");
        assertThat(get("/api/patients/" + id(kid)).body().get("guardianMissing").asBoolean()).isFalse();

        String consentPath = "/api/patients/" + id(kid) + "/links/" + l.body().get("id").asString() + "/consent";
        assertThat(post(consentPath, Map.of("method", "SIGNED_FORM", "identityChecked", false)).raw()).contains("identity-not-checked");
        var consented = post(consentPath, Map.of("method", "SIGNED_FORM", "identityChecked", true));
        assertThat(consented.status()).as(consented.raw()).isEqualTo(200);
        assertThat(consented.body().get("appAccess").asBoolean()).isTrue();
        assertThat(app("9800100001")).containsExactly(Map.entry("Rekha Bhuyar", "SELF"), Map.entry("Siya Bhuyar", "GUARDIAN"));

        // seen from the mother's record: the same link, turned round
        var fromMother = get("/api/patients/" + id(mother) + "/links").body().get(0);
        assertThat(fromMother.get("reverse").asBoolean()).isTrue();
        assertThat(fromMother.get("relation").asString()).isEqualTo("CHILD");
        assertThat(fromMother.get("name").asString()).isEqualTo("Siya Bhuyar");
        assertThat(fromMother.get("guardian").asBoolean()).isTrue();

        // decisions and consent go to the guardian
        var d = links.whoDecides(TestData.TENANT_A, UUID.fromString(id(kid)));
        assertThat(d.self()).isFalse();
        assertThat(d.guardians()).extracting(PatientDtos.PatientLink::name).containsExactly("Rekha Bhuyar");
        assertThat(links.whoDecides(TestData.TENANT_A, UUID.fromString(id(mother))).self()).isTrue();
    }

    @Test void onlyLinkedPeopleGetProxyAccess() throws Exception {
        var kid = child("Arnav Kathale", "9800200001", 12);     // a phone written on the record, but nobody linked
        var guardianLink = link(kid, Map.of("name", "Sunil Kathale", "phone", "9800200002", "relation", "FATHER",
            "guardian", true, "consentMethod", "VERBAL_WITNESSED", "identityChecked", true));
        assertThat(guardianLink.status()).as(guardianLink.raw()).isEqualTo(201);
        var uncle = link(kid, Map.of("name", "Prashant Kathale", "phone", "9800200003", "relation", "RELATIVE"));
        assertThat(uncle.body().get("guardian").asBoolean()).isFalse();

        assertThat(app("9800200001")).isEmpty();                               // the phone on the record
        assertThat(app("9800200002")).containsExactly(Map.entry("Arnav Kathale", "GUARDIAN"));
        assertThat(app("9800200003")).isEmpty();                               // family, not guardian
        assertThat(app("9800200099")).isEmpty();                               // anyone else

        // ending the link ends the access; it stays in the history
        String linkId = guardianLink.body().get("id").asString();
        var ended = post("/api/patients/" + id(kid) + "/links/" + linkId + "/end", Map.of("reason", "custody changed"));
        assertThat(ended.status()).isEqualTo(200);
        assertThat(app("9800200002")).isEmpty();
        assertThat(get("/api/patients/" + id(kid) + "/links").body()).hasSize(1);
        assertThat(get("/api/patients/" + id(kid) + "/links?includeEnded=true").body()).hasSize(2);
        assertThat(post("/api/patients/" + id(kid) + "/links/" + linkId + "/end", Map.of("reason", "again")).raw()).contains("link-ended");
        assertThat(get("/api/patients/" + id(kid)).body().get("guardianMissing").asBoolean()).isTrue();
    }

    @Test void guardianOnlyWhereNeededAndOnlyAnAdult() throws Exception {
        var adultA = adult("Nitin Bobade", "MALE", "9800300001");
        var adultB = adult("Manisha Bobade", "FEMALE", "9800300002");
        assertThat(link(adultA, Map.of("relatedPatientId", id(adultB), "relation", "SPOUSE", "guardian", true)).raw())
            .contains("guardian-not-needed");
        var spouse = link(adultA, Map.of("relatedPatientId", id(adultB), "relation", "SPOUSE"));
        assertThat(spouse.status()).isEqualTo(201);
        assertThat(link(adultB, Map.of("relatedPatientId", id(adultA), "relation", "SPOUSE")).raw()).contains("already-linked");
        assertThat(link(adultA, Map.of("relatedPatientId", id(adultA), "relation", "OTHER")).raw()).contains("link-to-itself");
        assertThat(link(adultA, Map.of("relation", "OTHER")).raw()).contains("link-person-required");
        assertThat(link(adultA, Map.of("name", "X", "relation", "OTHER", "consentMethod", "SIGNED_FORM", "identityChecked", true)).raw())
            .contains("consent-only-for-guardian");

        var teen = child("Om Bobade", null, 16);
        var little = child("Tanvi Bobade", null, 4);
        assertThat(link(little, Map.of("relatedPatientId", id(teen), "relation", "SIBLING", "guardian", true)).raw())
            .contains("guardian-must-be-adult");
        assertThat(link(little, Map.of("relatedPatientId", id(teen), "relation", "SIBLING")).status()).isEqualTo(201);

        // 18 today is an adult; one day short is a child
        var justAdult = child("Prachi Bobade", null, 18);
        assertThat(justAdult.get("minor").asBoolean()).isFalse();
        var m = new LinkedHashMap<String, Object>(Map.of("fullName", "Kunal Bobade", "sex", "MALE",
            "dateOfBirth", TODAY.minusYears(18).plusDays(1).toString(), "confirmedNew", true));
        var r = post("/api/patients", m);
        assertThat(r.body().get("minor").asBoolean()).isTrue();
    }

    @Test void adultWhoCannotDecide() throws Exception {
        var noNote = new LinkedHashMap<String, Object>(Map.of("fullName", "Gangabai Raut", "sex", "FEMALE", "ageYears", 84,
            "phone", "9800400001", "lacksCapacity", true, "confirmedNew", true));
        assertThat(post("/api/patients", noNote).raw()).contains("capacity-note-required");

        // registered together with her guardian (her son), whose consent is taken at the desk
        var withGuardian = new LinkedHashMap<String, Object>(noNote);
        withGuardian.put("capacityNote", "Advanced dementia; Dr. Kale, 12 Dec");
        withGuardian.put("guardian", Map.of("name", "Vilas Raut", "phone", "9800400002", "relation", "CHILD",
            "guardian", true, "consentMethod", "SIGNED_FORM", "identityChecked", true));
        var p = post("/api/patients", withGuardian);
        assertThat(p.status()).as(p.raw()).isEqualTo(201);
        assertThat(p.body().get("needsGuardian").asBoolean()).isTrue();
        assertThat(p.body().get("guardianMissing").asBoolean()).isFalse();
        assertThat(app("9800400001")).isEmpty();                                    // her own phone: no
        assertThat(app("9800400002")).containsExactly(Map.entry("Gangabai Raut", "GUARDIAN"));

        // she recovers: her own phone again, and the guardian link no longer opens her records
        var upd = new LinkedHashMap<String, Object>(Map.of("fullName", "Gangabai Raut", "sex", "FEMALE", "ageYears", 84,
            "phone", "9800400001", "preferredLanguage", "mr", "version", p.body().get("version").asInt(), "lacksCapacity", false));
        var recovered = send("PUT", "/api/patients/" + id(p.body()), "rita.reception", upd);
        assertThat(recovered.status()).as(recovered.raw()).isEqualTo(200);
        assertThat(recovered.body().get("needsGuardian").asBoolean()).isFalse();
        assertThat(app("9800400001")).containsExactly(Map.entry("Gangabai Raut", "SELF"));
        assertThat(app("9800400002")).isEmpty();
        assertThat(get("/api/patients/" + id(p.body()) + "/links").body().get(0).get("appAccess").asBoolean()).isFalse();
        assertThat(PatientRegistrationIT.asApp(TestData.TENANT_A)
            .sql("SELECT count(*) FROM audit_event WHERE entity_id = ?::uuid AND action IN ('patient.capacity.changed', 'patient.link.added')")
            .param(id(p.body())).query(Integer.class).single()).isEqualTo(2);
    }

    @Test void newbornIsLinkedToTheMother() throws Exception {
        var mother = adult("Pooja Tidke", "FEMALE", "9800500001");
        var baby = patient(new LinkedHashMap<>(Map.of("sex", "MALE", "newbornOfId", id(mother))));
        var l = get("/api/patients/" + id(baby) + "/links").body().get(0);
        assertThat(l.get("relation").asString()).isEqualTo("MOTHER");
        assertThat(l.get("guardian").asBoolean()).isTrue();
        assertThat(l.get("appAccess").asBoolean()).isFalse();
        assertThat(app("9800500001")).doesNotContainKey("Baby of Pooja Tidke");
        post("/api/patients/" + id(baby) + "/links/" + l.get("id").asString() + "/consent", Map.of("method", "SIGNED_FORM", "identityChecked", true));
        assertThat(app("9800500001")).containsEntry("Baby of Pooja Tidke", "GUARDIAN");

        // a mother who is herself a child is linked as family; her own guardian decides
        var teenMother = child("Komal Tidke", null, 16);
        var baby2 = patient(new LinkedHashMap<>(Map.of("sex", "FEMALE", "newbornOfId", id(teenMother))));
        var l2 = get("/api/patients/" + id(baby2) + "/links").body().get(0);
        assertThat(l2.get("guardian").asBoolean()).isFalse();
        assertThat(get("/api/patients/" + id(baby2)).body().get("guardianMissing").asBoolean()).isTrue();
    }

    @Test void permissions() throws Exception {
        var kid = child("Riya Wankhade", null, 9);
        String path = "/api/patients/" + id(kid) + "/links";
        var body = Map.<String, Object>of("name", "Asha Wankhade", "relation", "MOTHER", "guardian", true);
        assertThat(send("POST", path, "nina.nurse", body).status()).isEqualTo(403);
        assertThat(send("GET", path, "nina.nurse", null).status()).isEqualTo(200);
        assertThat(send("GET", path, "sunita.patient", null).status()).isEqualTo(401);
        assertThat(post(path, body).status()).isEqualTo(201);
        assertThat(post("/api/patients/" + UUID.randomUUID() + "/links", body).raw()).contains("patient-not-found");
    }
}
