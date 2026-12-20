package in.amracare.sync;

import in.amracare.support.DatabaseIT;
import in.amracare.support.TestClock;
import in.amracare.support.TestData;
import in.amracare.support.TestTokens;
import in.amracare.shared.UserError;
import org.junit.jupiter.api.AfterEach;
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
import java.time.*;
import java.time.temporal.TemporalAdjusters;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/** DEV-043 done-when: EC-56 (two hours offline at reception), EC-57 (two devices edit one patient), EC-58 (a removed device), EC-60 (sent twice). */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class SyncIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired TestClock.Settable clock;
    @Autowired in.amracare.numbering.NumberSeries numbers;
    final HttpClient http = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    static final String A = TestData.FACILITY_A.toString();
    static final LocalDate MON = LocalDate.of(2027, 3, 15).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    final String run = UUID.randomUUID().toString().substring(0, 6).toUpperCase(Locale.ROOT);
    static int phone = 0;

    @BeforeEach void setUp() {
        TestData.ensureSeeded();
        for (var s : Map.of("mrn", "TA1", "mrn-temp", "TT1").entrySet()) {
            try { numbers.configure(TestData.TENANT_A, TestData.FACILITY_A, s.getKey(), s.getValue()); }
            catch (UserError e) { if (!e.code().equals("series-exists")) throw e; }
        }
        clock.setIst(MON.atTime(9, 0));
    }
    @AfterEach void tearDown() { clock.reset(); }

    record Res(int status, JsonNode body, String raw) {}
    Res send(String method, String path, String token, String device, Object body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "application/json").header("X-Facility-Id", A)
            .header("Authorization", "Bearer " + token);
        if (!method.equals("GET")) b.header("Idempotency-Key", "k-" + UUID.randomUUID());
        if (device != null) b.header("X-Device", device);
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        var r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        return new Res(r.statusCode(), r.body().isBlank() ? null : json.readTree(r.body()), r.body());
    }
    Res ok(Res r) { assertThat(r.status()).as(r.raw()).isBetween(200, 204); return r; }

    record Dev(String cred, String code) {}
    Dev device(String name) throws Exception {
        String code = ok(send("POST", "/api/devices/codes", "ajay.admin", null, Map.of("name", name, "kind", "COUNTER"))).body().get("code").asString();
        var r = ok(send("POST", "/api/devices/register", "rita.reception", null, Map.of("code", code))).body();
        return new Dev(r.get("credential").asString(), r.get("seriesCode").asString());
    }
    JsonNode sync(Dev d, List<Map<String, Object>> commands) throws Exception {
        return ok(send("POST", "/api/sync", "rita.reception", d.cred(), Map.of("commands", commands))).body();
    }
    static Map<String, Object> cmd(long seq, String type, String part, Object body, Instant at) {
        return Map.of("commandId", UUID.randomUUID().toString(), "seq", seq, "type", type, "doneAt", at.toString(), "doneByName", "Rita (offline)", part, body);
    }
    Instant at(int hour, int min) { return MON.atTime(hour, min).atZone(ZoneId.of("Asia/Kolkata")).toInstant(); }
    String onlinePatient(String name) throws Exception {
        return ok(send("POST", "/api/patients", "rita.reception", null, Map.of("fullName", name, "sex", "FEMALE", "ageYears", 50,
            "phone", "98111" + String.format("%05d", (System.nanoTime() / 1000 + ++phone) % 100000), "locality", "Rajapeth", "confirmedNew", true))).body().get("id").asString();
    }
    Map<String, String> charges() throws Exception {
        ok(send("POST", "/api/charge-items/starter", "ajay.admin", null, null));
        Map<String, String> c = new HashMap<>();
        for (var x : ok(send("GET", "/api/charge-items", "bina.billing", null, null)).body()) c.put(x.get("code").asString(), x.get("id").asString());
        return c;
    }

    @Test void twoHoursOfflineWorkIsAppliedOnceInOrderWithTheCountersNumbers() throws Exception {   // EC-56, EC-60
        var d = device("Counter " + run);
        String fy = "2627";
        var state = ok(send("GET", "/api/sync/state", "rita.reception", d.cred(), null)).body();
        assertThat(state.get("lastSeq").asLong()).isZero();
        assertThat(state.get("lastBill").asLong()).isZero();
        assertThat(state.get("seriesCode").asString()).isEqualTo(d.code());

        // a doctor's session today, for the token
        String doctor = ok(send("POST", "/api/doctors", "ajay.admin", null, Map.of("fullName", "Dr. Offline " + run, "specialty", "General Medicine"))).body().get("id").asString();
        String rule = ok(send("POST", "/api/schedule-rules", "ajay.admin", null, Map.of("doctorId", doctor, "facilityId", A, "weekday", 1, "start", "09:00", "end", "13:00",
            "slotMinutes", 10))).body().get("id").asString();
        String sessionKey = "R:" + rule + ":" + MON;
        var c = charges();

        UUID p = UUID.randomUUID(), bill = UUID.randomUUID();
        String billNo = "B" + d.code() + "/" + fy + "/000001", receiptNo = "R" + d.code() + "/" + fy + "/000001";
        var commands = List.of(
            cmd(1, "PATIENT_REGISTER", "patient", Map.of("patientId", p.toString(), "fullName", "Offline Patient " + run, "sex", "MALE", "ageYears", 33,
                "phone", "98222" + String.format("%05d", (System.nanoTime() / 1000) % 100000), "locality", "Badnera"), at(9, 5)),
            cmd(2, "QUEUE_CHECKIN", "checkin", Map.of("sessionKey", sessionKey, "patientId", p.toString()), at(9, 6)),
            cmd(3, "BILL_CASH", "bill", Map.of("billId", bill.toString(), "patientId", p.toString(), "billNumber", billNo, "cash", "370", "receiptNumber", receiptNo,
                "lines", List.of(
                    Map.of("chargeItemId", c.get("OPD-CONSULT"), "description", "OPD consultation", "qty", 1, "unitPrice", "300.00", "taxRate", "0"),
                    Map.of("chargeItemId", c.get("OTH-COPY"), "description", "Copy of medical records (per page)", "sacCode", "998431", "qty", 7, "unitPrice", "10.00", "taxRate", "18"))),
                at(9, 20)));
        // the device sends the last one first: it waits
        var early = sync(d, List.of(commands.get(2)));
        assertThat(early.get("results").get(0).get("status").asString()).isEqualTo("WAITING");
        assertThat(early.get("lastSeq").asLong()).isZero();

        clock.setIst(MON.atTime(11, 10));   // two hours later the internet is back
        var res = sync(d, commands);
        assertThat(res.get("lastSeq").asLong()).isEqualTo(3);
        var r = res.get("results");
        assertThat(r.findValuesAsString("status")).containsExactly("APPLIED", "APPLIED", "APPLIED");
        assertThat(r.get(0).get("patientNumber").asString()).isNotBlank();
        assertThat(r.get(1).get("tokenNumber").asInt()).isEqualTo(1);
        assertThat(r.get(2).get("billNumber").asString()).isEqualTo(billNo);
        assertThat(r.get(2).get("receiptNumber").asString()).isEqualTo(receiptNo);

        // the bill is as the counter printed it, paid in cash
        var b = ok(send("GET", "/api/bills/" + bill, "bina.billing", null, null)).body();
        assertThat(b.get("number").asString()).isEqualTo(billNo);
        assertThat(b.get("payable").asString()).isEqualTo("370.00");
        assertThat(b.get("status").asString()).isEqualTo("FINAL");
        var acc = ok(send("GET", "/api/bills/" + bill + "/account", "rita.reception", null, null)).body();
        assertThat(acc.get("due").asString()).isEqualTo("0.00");
        assertThat(acc.get("payments").get(0).get("paidAt").asString()).startsWith(at(9, 20).toString().substring(0, 16));
        // the patient is in the queue by arrival time
        var q = ok(send("GET", "/api/queue?sessionKey=" + java.net.URLEncoder.encode(sessionKey, java.nio.charset.StandardCharsets.UTF_8), "rita.reception", null, null)).body();
        assertThat(q.toString()).contains("Offline Patient " + run);

        // EC-60: the power went off before the answer came; the device sends everything again: nothing is done twice
        var again = sync(d, commands);
        assertThat(again.get("results").findValuesAsString("status")).containsExactly("APPLIED", "APPLIED", "APPLIED");
        assertThat(again.get("results").get(2).get("billNumber").asString()).isEqualTo(billNo);
        assertThat(ok(send("GET", "/api/sync/state", "rita.reception", d.cred(), null)).body().get("lastBill").asLong()).isEqualTo(1);
        // a different command with a used number is refused
        var reused = sync(d, List.of(cmd(3, "PATIENT_UPDATE", "change", Map.of("patientId", p.toString(), "changes", Map.of("locality", Map.of("from", "Badnera", "to", "X"))), at(9, 30))));
        assertThat(reused.get("results").get(0).get("errorCode").asString()).isEqualTo("seq-used");

        // a business rule refusing a command keeps it as REJECTED and lets the next one through
        var next = sync(d, List.of(
            cmd(4, "BILL_CASH", "bill", Map.of("billId", UUID.randomUUID().toString(), "patientId", UUID.randomUUID().toString(), "billNumber", "B" + d.code() + "/" + fy + "/000002",
                "lines", List.of(Map.of("chargeItemId", c.get("OPD-CONSULT"), "description", "OPD consultation", "qty", 1, "unitPrice", "300.00", "taxRate", "0"))), at(9, 40)),
            cmd(5, "PATIENT_UPDATE", "change", Map.of("patientId", p.toString(), "changes", Map.of("locality", Map.of("from", "Badnera", "to", "Amravati Camp"))), at(9, 45))));
        assertThat(next.get("results").get(0).get("status").asString()).isEqualTo("REJECTED");
        assertThat(next.get("results").get(0).get("errorCode").asString()).isEqualTo("patient-not-found");
        assertThat(next.get("results").get(1).get("status").asString()).isEqualTo("APPLIED");
        assertThat(next.get("lastSeq").asLong()).isEqualTo(5);

        // only a registered, active device may send, and only someone allowed to do the work
        assertThat(send("POST", "/api/sync", "rita.reception", null, Map.of("commands", List.of())).status()).isEqualTo(403);
        var nurse = send("POST", "/api/sync", "nina.nurse", d.cred(), Map.of("commands", List.of(
            cmd(6, "BILL_CASH", "bill", Map.of("billId", UUID.randomUUID().toString(), "patientId", p.toString(), "billNumber", "B" + d.code() + "/" + fy + "/000002",
                "lines", List.of(Map.of("chargeItemId", c.get("OPD-CONSULT"), "description", "OPD consultation", "qty", 1, "unitPrice", "300.00", "taxRate", "0"))), at(10, 0)))));
        assertThat(nurse.body().get("results").get(0).get("status").asString()).isEqualTo("STOPPED");
        assertThat(nurse.body().get("lastSeq").asLong()).isEqualTo(5);   // not used up: someone allowed can send it
    }

    @Test void twoDevicesEditingOnePatientMergeByFieldAndLeaveTheRestToASupervisor() throws Exception {   // EC-57
        var d1 = device("Desk 1 " + run);
        var d2 = device("Desk 2 " + run);
        String p = onlinePatient("Shared Patient " + run);
        var rec = ok(send("GET", "/api/patients/" + p, "rita.reception", null, null)).body();
        String phone = rec.get("phone").asString();
        // both read the same record offline; desk 1 changes the phone and locality, desk 2 the locality and the name
        sync(d1, List.of(cmd(1, "PATIENT_UPDATE", "change", Map.of("patientId", p, "changes", Map.of(
            "phone", Map.of("from", phone, "to", "9822099999"), "locality", Map.of("from", "Rajapeth", "to", "Camp"))), at(9, 10))));
        var r2 = sync(d2, List.of(cmd(1, "PATIENT_UPDATE", "change", Map.of("patientId", p, "changes", Map.of(
            "locality", Map.of("from", "Rajapeth", "to", "Sai Nagar"), "fullName", Map.of("from", "Shared Patient " + run, "to", "Shared Patient Kale " + run))), at(9, 12))));
        assertThat(r2.get("results").get(0).get("conflicts").asInt()).isEqualTo(1);
        var now = ok(send("GET", "/api/patients/" + p, "rita.reception", null, null)).body();
        assertThat(now.get("phone").asString()).endsWith("9822099999");        // only desk 1 changed it
        assertThat(now.get("fullName").asString()).isEqualTo("Shared Patient Kale " + run);   // only desk 2 changed it
        assertThat(now.get("locality").asString()).isEqualTo("Camp");          // first in; desk 2's is a difference to decide

        assertThat(send("GET", "/api/sync/conflicts", "rita.reception", null, null).status()).isEqualTo(403);
        var list = ok(send("GET", "/api/sync/conflicts", "ajay.admin", null, null)).body();
        JsonNode mine = null;
        for (var x : list) if (x.get("patientId").asString().equals(p)) mine = x;
        assertThat(mine).isNotNull();
        assertThat(mine.get("field").asString()).isEqualTo("locality");
        assertThat(mine.get("serverValue").asString()).isEqualTo("Camp");
        assertThat(mine.get("deviceValue").asString()).isEqualTo("Sai Nagar");
        assertThat(mine.get("deviceName").asString()).isEqualTo("Desk 2 " + run);
        ok(send("POST", "/api/sync/conflicts/" + mine.get("id").asString() + "/resolve", "ajay.admin", null, Map.of("choice", "USE_DEVICE")));
        assertThat(ok(send("GET", "/api/patients/" + p, "rita.reception", null, null)).body().get("locality").asString()).isEqualTo("Sai Nagar");
        assertThat(send("POST", "/api/sync/conflicts/" + mine.get("id").asString() + "/resolve", "ajay.admin", null, Map.of("choice", "KEEP")).raw())
            .contains("conflict-not-open");

        // a patient registered offline who may already exist is registered, and a supervisor is asked
        var d3 = device("Desk 3 " + run);
        sync(d3, List.of(cmd(1, "PATIENT_REGISTER", "patient", Map.of("patientId", UUID.randomUUID().toString(), "fullName", "Shared Patient Kale " + run,
            "sex", "FEMALE", "ageYears", 50, "phone", "9822099999"), at(9, 30))));
        boolean dupe = false;
        for (var x : ok(send("GET", "/api/sync/conflicts", "ajay.admin", null, null)).body())
            if (x.get("kind").asString().equals("DUPLICATE") && x.get("detail").asString().contains("Shared Patient Kale " + run)) {
                dupe = true;
                ok(send("POST", "/api/sync/conflicts/" + x.get("id").asString() + "/resolve", "ajay.admin", null, Map.of("choice", "NOTED")));
            }
        assertThat(dupe).isTrue();
    }

    @Test void aRemovedDeviceCannotSendItsOfflineWork() throws Exception {   // EC-58
        var d = device("Lost tablet " + run);
        String id = d.cred().substring(0, d.cred().indexOf('.'));
        ok(send("POST", "/api/devices/" + id + "/revoke", "ajay.admin", null, Map.of("reason", "Lost")));
        var r = send("POST", "/api/sync", "rita.reception", d.cred(), Map.of("commands", List.of(cmd(1, "PATIENT_REGISTER", "patient",
            Map.of("patientId", UUID.randomUUID().toString(), "fullName", "Never " + run, "sex", "MALE", "ageYears", 20), at(9, 0)))));
        assertThat(r.status()).isEqualTo(403);
        assertThat(r.body().get("code").asString()).isEqualTo("device-revoked");
    }
}
