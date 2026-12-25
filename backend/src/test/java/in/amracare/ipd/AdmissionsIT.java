package in.amracare.ipd;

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
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;

/** DEV-051 done-when: EC-32 (one patient per bed, the second save refused clearly) and EC-33 (a transfer ends one bed
 *  and starts the next at the same minute). Also: a bed being cleaned cannot be given (EC-35), who may admit. */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class AdmissionsIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired TestClock.Settable clock;
    @Autowired JdbcClient jdbc;
    @Autowired TransactionTemplate tx;
    @Autowired in.amracare.numbering.NumberSeries numbers;
    final HttpClient http = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    static final String A = TestData.FACILITY_A.toString();
    final String run = UUID.randomUUID().toString().substring(0, 6).toUpperCase(Locale.ROOT);
    static int phone;

    @BeforeEach void setUp() {
        TestData.ensureSeeded();
        for (var s : Map.of("mrn", "TA1", "mrn-temp", "TT1").entrySet()) {
            try { numbers.configure(TestData.TENANT_A, TestData.FACILITY_A, s.getKey(), s.getValue()); }
            catch (in.amracare.shared.UserError e) { if (!e.code().equals("series-exists")) throw e; }
        }
        clock.setIst(LocalDateTime.of(2027, 3, 8, 9, 5, 20));
    }
    @AfterEach void tearDown() { clock.reset(); }

    record Res(int status, JsonNode body, String raw) {}
    Res send(String method, String path, String token, Object body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Authorization", "Bearer " + token).header("Content-Type", "application/json").header("X-Facility-Id", A);
        if (!method.equals("GET")) b.header("Idempotency-Key", "k-" + UUID.randomUUID());
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        var r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        return new Res(r.statusCode(), r.body().isBlank() ? null : json.readTree(r.body()), r.body());
    }
    Res ok(Res r) { assertThat(r.status()).as(r.raw()).isBetween(200, 204); return r; }
    static String id(JsonNode n) { return n.get("id").asString(); }

    String patient(String name) throws Exception {
        return id(ok(send("POST", "/api/patients", "rita.reception", Map.of("fullName", name + " " + run, "sex", "MALE", "ageYears", 50,
            "phone", "98071" + String.format("%05d", (System.nanoTime() / 1000 + ++phone) % 100000), "confirmedNew", true))).body());
    }
    /** A ward with beds G1-G3 (General ₹1,500) and I1 (ICU ₹6,000). */
    Map<String, String> ward() throws Exception {
        Map<String, String> beds = new HashMap<>();
        String gen = id(ok(send("POST", "/api/charge-items", "ajay.admin", Map.of("code", "AG" + run, "name", "Adm general " + run, "kind", "ROOM", "price", "1500", "taxCategory", "EXEMPT"))).body());
        String icu = id(ok(send("POST", "/api/charge-items", "ajay.admin", Map.of("code", "AI" + run, "name", "Adm ICU " + run, "kind", "ROOM", "price", "6000", "taxCategory", "EXEMPT"))).body());
        String cg = id(ok(send("POST", "/api/bed-classes", "ajay.admin", Map.of("name", "Adm General " + run, "chargeItemId", gen))).body());
        String ci = id(ok(send("POST", "/api/bed-classes", "ajay.admin", Map.of("name", "Adm ICU " + run, "chargeItemId", icu))).body());
        String w = id(ok(send("POST", "/api/wards", "ajay.admin", Map.of("name", "Adm ward " + run, "kind", "GENERAL"))).body());
        ok(send("POST", "/api/wards/" + w + "/beds", "ajay.admin", Map.of("bedClassId", cg, "codes", List.of("G1", "G2", "G3"))));
        var wardNode = ok(send("POST", "/api/wards/" + w + "/beds", "ajay.admin", Map.of("bedClassId", ci, "codes", List.of("I1")))).body();
        for (var b : wardNode.get("beds")) beds.put(b.get("code").asString(), id(b));
        return beds;
    }
    String doctor() throws Exception {
        return id(ok(send("POST", "/api/doctors", "ajay.admin", Map.of("fullName", "Dr. Ward " + run, "specialty", "General Medicine"))).body());
    }
    JsonNode bed(String bedId) throws Exception {
        for (var w : ok(send("GET", "/api/bed-board", "nina.nurse", null)).body().get("wards"))
            for (var b : w.get("beds")) if (id(b).equals(bedId)) return b;
        throw new AssertionError(bedId);
    }

    @Test void ec32OneBedOnePatientEvenWhenTwoDesksSaveAtOnce() throws Exception {
        var beds = ward();
        String doc = doctor(), p1 = patient("Concurrent One"), p2 = patient("Concurrent Two");
        // two desks give G1 at the same moment: exactly one gets it, the other a clear message
        var pool = Executors.newFixedThreadPool(2);
        var start = new CountDownLatch(1);
        List<Future<Res>> tries = new ArrayList<>();
        for (String p : List.of(p1, p2)) tries.add(pool.submit(() -> { start.await(); return send("POST", "/api/admissions", "rita.reception",
            Map.of("patientId", p, "bedId", beds.get("G1"), "doctorId", doc, "reason", "Fever for five days")); }));
        start.countDown();
        List<Res> results = new ArrayList<>();
        for (var f : tries) results.add(f.get(30, TimeUnit.SECONDS));
        pool.shutdown();
        assertThat(results.stream().map(Res::status).sorted().toList()).containsExactly(201, 422);
        assertThat(results.stream().filter(r -> r.status() == 422).findFirst().orElseThrow().raw()).contains("bed-taken").contains("G1");
        var bed = bed(beds.get("G1"));
        assertThat(bed.get("status").asString()).isEqualTo("OCCUPIED");
        int open = tx.execute(t -> { TenantScope.apply(jdbc, TestData.TENANT_A);
            return jdbc.sql("SELECT count(*) FROM bed_assignment WHERE bed_id = ?::uuid AND ended_at IS NULL").param(beds.get("G1")).query(Integer.class).single(); });
        assertThat(open).isEqualTo(1);

        // the database itself refuses a second open assignment for the bed, whatever the code does
        String admitted = results.stream().filter(r -> r.status() == 201).findFirst().orElseThrow().body().get("id").asString();
        Throwable refused = null;
        try {
            tx.executeWithoutResult(t -> { TenantScope.apply(jdbc, TestData.TENANT_A);
                jdbc.sql("INSERT INTO bed_assignment (id, tenant_id, admission_id, bed_id, started_at, started_by) VALUES (gen_random_uuid(), ?, ?::uuid, ?::uuid, date_trunc('minute', now()), 'x')")
                    .params(TestData.TENANT_A, admitted, beds.get("G1")).update(); });
        } catch (RuntimeException e) { refused = e; }
        assertThat(refused).as("unique index bed_assignment_open_bed").isNotNull();

        // a patient already in a bed is not admitted again; the other patient goes to G2
        String already = results.stream().filter(r -> r.status() == 201).findFirst().orElseThrow().body().get("patientId").asString();
        assertThat(send("POST", "/api/admissions", "nina.nurse", Map.of("patientId", already, "bedId", beds.get("G2"), "doctorId", doc, "reason", "Again")).raw())
            .contains("patient-already-admitted").contains("G1");
        String other = already.equals(p1) ? p2 : p1;
        var a2 = ok(send("POST", "/api/admissions", "nina.nurse", Map.of("patientId", other, "bedId", beds.get("G2"), "doctorId", doc, "reason", "Fever for five days"))).body();
        assertThat(a2.get("number").asString()).matches("IP/\\d{4}/\\d{6}");
        assertThat(a2.get("currentStay").get("bedCode").asString()).isEqualTo("G2");
    }

    @Test void ec33TransferMidDayEndsOneBedAndStartsTheNextAtTheSameMinute() throws Exception {
        var beds = ward();
        String doc = doctor(), p = patient("Transfer");
        var a = ok(send("POST", "/api/admissions", "rita.reception", Map.of("patientId", p, "bedId", beds.get("G1"), "doctorId", doc,
            "reason", "Chest pain, observation", "expectedDischargeOn", "2027-03-12"))).body();
        assertThat(a.get("admittedAt").asString()).isEqualTo("2027-03-08T03:35:00Z");   // 09:05 IST, to the minute
        assertThat(bed(beds.get("G1")).get("expectedDischargeOn").asString()).isEqualTo("2027-03-12");

        // EC-35: a bed being cleaned cannot take the patient; a taken bed cannot either
        tx.executeWithoutResult(t -> { TenantScope.apply(jdbc, TestData.TENANT_A);
            jdbc.sql("UPDATE bed SET status = 'CLEANING' WHERE id = ?::uuid").param(beds.get("G3")).update(); });
        assertThat(send("POST", "/api/admissions/" + id(a) + "/transfer", "nina.nurse", Map.of("bedId", beds.get("G3"), "version", a.get("version").asInt())).raw()).contains("bed-cleaning");
        assertThat(send("POST", "/api/admissions/" + id(a) + "/transfer", "nina.nurse", Map.of("bedId", beds.get("G1"), "version", a.get("version").asInt())).raw()).contains("transfer-same-bed");

        // mid-day, at 14:37:42, to the ICU
        clock.setIst(LocalDateTime.of(2027, 3, 8, 14, 37, 42));
        var t = ok(send("POST", "/api/admissions/" + id(a) + "/transfer", "nina.nurse", Map.of("bedId", beds.get("I1"), "note", "Needs monitoring", "version", a.get("version").asInt()))).body();
        var stays = t.get("stays");
        assertThat(stays.size()).isEqualTo(2);
        assertThat(stays.get(0).get("bedCode").asString()).isEqualTo("G1");
        assertThat(stays.get(0).get("endReason").asString()).isEqualTo("TRANSFER");
        assertThat(stays.get(0).get("endedAt").asString()).isEqualTo("2027-03-08T09:07:00Z");
        assertThat(stays.get(1).get("startedAt").asString()).isEqualTo(stays.get(0).get("endedAt").asString());   // the same minute
        assertThat(stays.get(1).get("bedClassName").asString()).isEqualTo("Adm ICU " + run);
        assertThat(stays.get(1).get("dailyRate").asString()).isEqualTo("6000.00");
        assertThat(stays.get(1).get("note").asString()).isEqualTo("Needs monitoring");
        assertThat(t.get("currentStay").get("bedCode").asString()).isEqualTo("I1");

        // the old bed goes to cleaning; the new one is taken, keeping the expected discharge
        assertThat(bed(beds.get("G1")).get("status").asString()).isEqualTo("CLEANING");
        var i1 = bed(beds.get("I1"));
        assertThat(i1.get("status").asString()).isEqualTo("OCCUPIED");
        assertThat(i1.get("expectedDischargeOn").asString()).isEqualTo("2027-03-12");

        // a stale screen cannot transfer again
        assertThat(send("POST", "/api/admissions/" + id(a) + "/transfer", "nina.nurse", Map.of("bedId", beds.get("G2"), "version", a.get("version").asInt())).raw()).contains("admission-changed");

        // the doctor sets the discharge for today: the board shows it due
        assertThat(send("PUT", "/api/admissions/" + id(a), "dev.doctor", Map.of("doctorId", doc, "expectedDischargeOn", "2027-03-07", "version", t.get("version").asInt())).raw()).contains("discharge-in-past");
        var c = ok(send("PUT", "/api/admissions/" + id(a), "dev.doctor", Map.of("doctorId", doc, "expectedDischargeOn", "2027-03-08", "version", t.get("version").asInt()))).body();
        assertThat(c.get("expectedDischargeOn").asString()).isEqualTo("2027-03-08");
        assertThat(bed(beds.get("I1")).get("boardState").asString()).isEqualTo("DISCHARGE_DUE");

        // the patient's list and the in-patient list
        assertThat(ok(send("GET", "/api/admissions?patientId=" + p, "rita.reception", null)).body().get(0).get("number").asString()).isEqualTo(a.get("number").asString());
        assertThat(ok(send("GET", "/api/admissions", "nina.nurse", null)).body().valueStream().anyMatch(x -> id(x).equals(id(a)))).isTrue();

        // audited
        int audited = tx.execute(x -> { TenantScope.apply(jdbc, TestData.TENANT_A);
            return jdbc.sql("SELECT count(*) FROM audit_event WHERE entity_id = ?::uuid AND action IN ('ipd.admitted', 'ipd.transferred', 'ipd.admission_changed')").param(id(a)).query(Integer.class).single(); });
        assertThat(audited).isEqualTo(3);
    }

    @Test void whoMayAdmitAndWhatOthersSee() throws Exception {
        var beds = ward();
        String doc = doctor(), p = patient("Rights");
        var body = Map.of("patientId", p, "bedId", beds.get("G1"), "doctorId", doc, "reason", "Dengue suspected");
        assertThat(send("POST", "/api/admissions", "dev.doctor", body).status()).isEqualTo(403);       // doctors order admission; the desk admits
        assertThat(send("POST", "/api/admissions", "bina.billing", body).status()).isEqualTo(403);
        assertThat(send("POST", "/api/admissions", "rita.reception", Map.of("patientId", p, "bedId", beds.get("G1"), "doctorId", doc, "reason", "x")).status()).isEqualTo(400);
        var a = ok(send("POST", "/api/admissions", "rita.reception", body)).body();
        assertThat(send("GET", "/api/admissions/" + id(a), "bina.billing", null).status()).isEqualTo(200);   // billing reads (PATIENT_READ) for the IPD bill
        assertThat(send("GET", "/api/admissions/" + id(a), "pete.platform-ops", null).status()).isEqualTo(403);

        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/admissions/" + id(a)))
            .header("Authorization", "Bearer bob.admin~" + TestData.TENANT_B + "~" + TestData.FACILITY_B).header("X-Facility-Id", TestData.FACILITY_B.toString()).GET().build();
        assertThat(http.send(b, HttpResponse.BodyHandlers.ofString()).body()).contains("admission-not-found");
    }

    /** DEV-052 done-when, EC-35: a released bed shows cleaning and cannot be given until housekeeping marks it ready. */
    @Test void ec35AReleasedBedIsCleanedBeforeItIsGivenAgain() throws Exception {
        var beds = ward();
        String doc = doctor(), p1 = patient("Clean One"), p2 = patient("Clean Two");
        var a = ok(send("POST", "/api/admissions", "rita.reception", Map.of("patientId", p1, "bedId", beds.get("G1"), "doctorId", doc, "reason", "Typhoid"))).body();
        clock.setIst(LocalDateTime.of(2027, 3, 8, 10, 0));
        ok(send("POST", "/api/admissions/" + id(a) + "/transfer", "nina.nurse", Map.of("bedId", beds.get("G2"), "version", a.get("version").asInt())));

        // G1 is waiting for cleaning, and cannot take the next patient
        clock.setIst(LocalDateTime.of(2027, 3, 8, 10, 25));
        var hk = ok(send("GET", "/api/housekeeping", "rita.reception", null)).body();
        var task = hk.get("open").valueStream().filter(t -> t.get("bedId").asString().equals(beds.get("G1"))).findFirst().orElseThrow();
        assertThat(task.get("reason").asString()).isEqualTo("TRANSFER");
        assertThat(task.get("minutes").asInt()).isEqualTo(25);
        assertThat(bed(beds.get("G1")).get("boardState").asString()).isEqualTo("CLEANING");
        assertThat(send("POST", "/api/admissions", "rita.reception", Map.of("patientId", p2, "bedId", beds.get("G1"), "doctorId", doc, "reason", "Fever")).raw()).contains("bed-cleaning");

        // only nurses and admins mark it cleaned; then the bed is free and can be given
        assertThat(send("POST", "/api/housekeeping/" + id(task) + "/done", "rita.reception", null).status()).isEqualTo(403);
        clock.setIst(LocalDateTime.of(2027, 3, 8, 10, 40));
        assertThat(ok(send("POST", "/api/housekeeping/" + id(task) + "/done", "nina.nurse", null)).body().get("status").asString()).isEqualTo("FREE");
        assertThat(send("POST", "/api/housekeeping/" + id(task) + "/done", "nina.nurse", null).raw()).contains("task-done");
        hk = ok(send("GET", "/api/housekeeping", "nina.nurse", null)).body();
        var done = hk.get("doneToday").valueStream().filter(t -> id(t).equals(id(task))).findFirst().orElseThrow();
        assertThat(done.get("minutes").asInt()).isEqualTo(40);
        assertThat(hk.get("open").valueStream().noneMatch(t -> id(t).equals(id(task)))).isTrue();
        assertThat(hk.get("averageMinutesToday").isNull()).isFalse();
        ok(send("POST", "/api/admissions", "rita.reception", Map.of("patientId", p2, "bedId", beds.get("G1"), "doctorId", doc, "reason", "Fever")));

        // marking a cleaning bed free from the board closes its task too
        var a2 = ok(send("GET", "/api/admissions?patientId=" + p1, "nina.nurse", null)).body().get(0);
        ok(send("POST", "/api/admissions/" + id(a2) + "/transfer", "nina.nurse", Map.of("bedId", beds.get("G3"), "version", a2.get("version").asInt())));
        var g2 = bed(beds.get("G2"));
        ok(send("POST", "/api/beds/" + beds.get("G2") + "/status", "nina.nurse", Map.of("status", "FREE", "version", g2.get("version").asInt())));
        int open = tx.execute(t -> { TenantScope.apply(jdbc, TestData.TENANT_A);
            return jdbc.sql("SELECT count(*) FROM housekeeping_task WHERE bed_id = ?::uuid AND done_at IS NULL").param(beds.get("G2")).query(Integer.class).single(); });
        assertThat(open).isZero();

        // another branch cannot touch the task
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/housekeeping/" + id(task) + "/done"))
            .header("Authorization", "Bearer two-ajay.admin").header("X-Facility-Id", TestData.FACILITY_A2.toString()).header("Idempotency-Key", "k-" + UUID.randomUUID())
            .POST(HttpRequest.BodyPublishers.noBody()).build();
        assertThat(http.send(b, HttpResponse.BodyHandlers.ofString()).body()).contains("task-not-found");
    }

    /** DEV-053 done-when, EC-22: scanning the wristband confirms identity for ward medicines. */
    @Test void ec22TheWristbandConfirmsWhoGetsTheMedicine() throws Exception {
        var beds = ward();
        String doc = doctor(), p1 = patient("Band One"), p2 = patient("Band Two");
        var a1 = ok(send("POST", "/api/admissions", "rita.reception", Map.of("patientId", p1, "bedId", beds.get("G1"), "doctorId", doc, "reason", "Pneumonia"))).body();
        var a2 = ok(send("POST", "/api/admissions", "rita.reception", Map.of("patientId", p2, "bedId", beds.get("G2"), "doctorId", doc, "reason", "Pneumonia"))).body();
        String meds = "/api/admissions/" + id(a1) + "/medicines";

        // the doctor orders; a nurse cannot
        var para = Map.of("drug", "Paracetamol 500 mg tablet", "dose", "1 tablet", "route", "ORAL", "frequency", "TDS");
        assertThat(send("POST", meds, "nina.nurse", para).status()).isEqualTo(403);
        ok(send("POST", meds, "dev.doctor", para));
        ok(send("POST", meds, "dev.doctor", Map.of("drug", "Ceftriaxone 1 g injection", "dose", "1 g", "route", "IV", "frequency", "STAT", "instructions", "Slow over 3 minutes")));
        var round = ok(send("POST", meds, "dev.doctor", Map.of("drug", "Ondansetron 4 mg", "dose", "4 mg", "route", "IV", "frequency", "SOS"))).body();
        assertThat(round.get("wristbandCode").asString()).isEqualTo("AMRW1:" + a1.get("number").asString());
        assertThat(round.get("bedCode").asString()).isEqualTo("G1");
        var orders = round.get("orders");
        String paraId = id(orders.get(0)), statId = id(orders.get(1)), sosId = id(orders.get(2));
        assertThat(orders.get(0).get("slots").valueStream().map(x -> x.get("at").asString()).toList()).containsExactly("2027-03-08T08:30:00Z", "2027-03-08T14:30:00Z");   // 14:00, 20:00 IST
        var stat = orders.get(1).get("slots").get(0);
        assertThat(stat.get("state").asString()).isEqualTo("DUE");

        // EC-22: the other patient's wristband is refused, by name; no scan and no reason is refused
        String band1 = "AMRW1:" + a1.get("number").asString(), band2 = "AMRW1:" + a2.get("number").asString();
        var wrong = send("POST", meds + "/" + statId + "/doses", "nina.nurse", Map.of("slotAt", stat.get("at").asString(), "status", "GIVEN", "wristbandCode", band2));
        assertThat(wrong.raw()).contains("wristband-mismatch").contains("Band Two " + run).contains("Band One " + run);
        assertThat(send("POST", meds + "/" + statId + "/doses", "nina.nurse", Map.of("slotAt", stat.get("at").asString(), "status", "GIVEN", "wristbandCode", band2, "overrideReason", "Trust me")).raw())
            .contains("wristband-mismatch");   // a wrong band is never overridden
        assertThat(send("POST", meds + "/" + statId + "/doses", "nina.nurse", Map.of("slotAt", stat.get("at").asString(), "status", "GIVEN")).raw()).contains("wristband-needed");
        assertThat(send("POST", meds + "/" + statId + "/doses", "dev.doctor", Map.of("slotAt", stat.get("at").asString(), "status", "GIVEN", "wristbandCode", band1)).status()).isEqualTo(403);
        assertThat(send("POST", meds + "/" + statId + "/doses", "ajay.admin", Map.of("slotAt", stat.get("at").asString(), "status", "GIVEN", "wristbandCode", band1)).status()).isEqualTo(403);
        round = ok(send("POST", meds + "/" + statId + "/doses", "nina.nurse", Map.of("slotAt", stat.get("at").asString(), "status", "GIVEN", "wristbandCode", band1))).body();
        var given = round.get("orders").get(1).get("slots").get(0);
        assertThat(given.get("state").asString()).isEqualTo("RECORDED");
        assertThat(given.get("dose").get("wristbandScanned").asBoolean()).isTrue();
        assertThat(send("POST", meds + "/" + statId + "/doses", "nina.nurse", Map.of("slotAt", stat.get("at").asString(), "status", "GIVEN", "wristbandCode", band1)).raw()).contains("dose-recorded");

        // dose times: not before an hour ahead, only the order's own times
        assertThat(send("POST", meds + "/" + paraId + "/doses", "nina.nurse", Map.of("slotAt", "2027-03-08T14:30:00Z", "status", "GIVEN", "wristbandCode", band1)).raw()).contains("dose-too-early");
        assertThat(send("POST", meds + "/" + paraId + "/doses", "nina.nurse", Map.of("slotAt", "2027-03-08T09:30:00Z", "status", "GIVEN", "wristbandCode", band1)).raw()).contains("dose-not-scheduled");

        // 13:30: the 14:00 dose is due; the scanner is broken, so a reason is recorded instead
        clock.setIst(LocalDateTime.of(2027, 3, 8, 13, 30));
        round = ok(send("POST", meds + "/" + paraId + "/doses", "nina.nurse", Map.of("slotAt", "2027-03-08T08:30:00Z", "status", "GIVEN", "overrideReason", "Scanner not charging"))).body();
        var d = round.get("orders").get(0).get("slots").get(0).get("dose");
        assertThat(d.get("wristbandScanned").asBoolean()).isFalse();
        assertThat(d.get("overrideReason").asString()).isEqualTo("Scanner not charging");

        // 21:30: the 20:00 dose is overdue; refused doses need a note, not a scan
        clock.setIst(LocalDateTime.of(2027, 3, 8, 21, 30));
        var r = ok(send("GET", meds, "nina.nurse", null)).body();
        assertThat(r.get("orders").get(0).get("slots").get(1).get("state").asString()).isEqualTo("OVERDUE");
        assertThat(send("POST", meds + "/" + paraId + "/doses", "nina.nurse", Map.of("slotAt", "2027-03-08T14:30:00Z", "status", "REFUSED")).raw()).contains("dose-note-needed");
        ok(send("POST", meds + "/" + paraId + "/doses", "nina.nurse", Map.of("slotAt", "2027-03-08T14:30:00Z", "status", "REFUSED", "note", "Vomiting, will retry")));

        // an as-needed dose has no time
        round = ok(send("POST", meds + "/" + sosId + "/doses", "nina.nurse", Map.of("status", "GIVEN", "wristbandCode", band1, "note", "Nausea"))).body();
        assertThat(round.get("orders").get(2).get("asNeeded").size()).isEqualTo(1);

        // the doctor stops paracetamol: tomorrow it has no dose times
        assertThat(send("POST", meds + "/" + paraId + "/stop", "nina.nurse", Map.of("reason", "Afebrile")).status()).isEqualTo(403);
        ok(send("POST", meds + "/" + paraId + "/stop", "dev.doctor", Map.of("reason", "Afebrile for 24 hours")));
        var tomorrow = ok(send("GET", meds + "?day=2027-03-09", "nina.nurse", null)).body();
        assertThat(tomorrow.get("orders").valueStream().noneMatch(o -> id(o).equals(paraId))).isTrue();

        // who reads the round: clinical staff; not reception or billing
        assertThat(send("GET", meds, "rita.reception", null).status()).isEqualTo(403);
        assertThat(send("GET", meds, "bina.billing", null).status()).isEqualTo(403);

        int mismatches = tx.execute(t -> { TenantScope.apply(jdbc, TestData.TENANT_A);
            return jdbc.sql("SELECT count(*) FROM audit_event WHERE entity_id = ?::uuid AND action = 'ipd.wristband_mismatch'").param(id(a1)).query(Integer.class).single(); });
        assertThat(mismatches).isEqualTo(2);
    }
}
