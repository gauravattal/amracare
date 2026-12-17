package in.amracare.notification;

import in.amracare.shared.Lang;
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
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;

/**
 * DEV-026A: messages go to the patient app first (free), and only then to what the hospital pays for.
 * Each test uses fresh numbers (+91987xxxxxxx) because rows stay between tests.
 */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestTokens.class)
class AppNotificationsIT extends DatabaseIT {
    static final UUID A = TestData.TENANT_A;
    static final AtomicInteger next = new AtomicInteger(1);
    static final Map<String, String> TOKEN = Map.of("hospital", "Sai Clinic", "token", "11", "doctor", "Dr. Deshmukh");

    @Autowired Notifications notifications;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcClient jdbc;
    @Autowired FakeWhatsAppGateway whatsapp;
    @Autowired FakeSmsGateway sms;
    @Autowired FakePushGateway push;
    @LocalServerPort int port;
    final HttpClient http = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();

    @BeforeEach void seed() { TestData.ensureSeeded(); }

    static final long RUN = System.currentTimeMillis() / 1000 % 10_000;
    /** Ten digits, without +91; different on every run, so a reused database does not mix runs */
    static String number() { return "987" + String.format("%04d%03d", RUN, next.getAndIncrement()); }

    record Res(int status, JsonNode body, String raw) {}
    Res send(String method, String path, String token, Object body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Authorization", "Bearer " + token).header("Content-Type", "application/json");
        if (!method.equals("GET")) b.header("Idempotency-Key", "k-" + UUID.randomUUID());
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        var r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        return new Res(r.statusCode(), r.body().isBlank() ? null : json.readTree(r.body()), r.body());
    }
    String patient(String number) { return "p" + number + ".patient"; }
    void registerApp(String number, String pushToken) throws Exception {
        var r = send("POST", "/api/patient/devices", patient(number), Map.of("pushToken", pushToken, "platform", "android"));
        assertThat(r.status()).as(r.raw()).isEqualTo(204);
    }
    UUID queue(String number, String template, Map<String, String> params) {
        return tx.execute(s -> notifications.send(new NotificationRequest(A, null, "+91" + number, Lang.MR, template, params, null))).id();
    }
    Map<String, Object> row(UUID id) {
        return tx.execute(s -> { jdbc.sql("SELECT set_config('app.tenant_id', ?, true)").param(A.toString()).query(String.class).single();
            return jdbc.sql("SELECT status, channel, fallback_reason FROM notification_message WHERE id = ?").param(id).query().singleRow(); });
    }
    Map<String, Object> awaitDone(UUID id) {
        await().atMost(Duration.ofSeconds(15)).until(() -> !"queued".equals(row(id).get("status")));
        return row(id);
    }
    long whatsappTo(String number) { return whatsapp.sent().stream().filter(s -> s.to().equals("+91" + number)).count(); }
    long smsTo(String number) { return sms.sent().stream().filter(s -> s.to().equals("+91" + number)).count(); }
    long pushesTo(String token) { return push.sent().stream().filter(s -> s.token().equals(token)).count(); }

    // ------------------------------------------------------------ app first

    @Test void withTheAppTheMessageGoesOnlyToTheAppWhateverTheHospitalPaysFor() throws Exception {
        TestData.messageFallback(tx, jdbc, A, "WHATSAPP_SMS");
        String n = number(), token = "ExponentPushToken[app-" + n + "]";
        registerApp(n, token);
        UUID id = queue(n, "opd.token_issued", TOKEN);
        assertThat(awaitDone(id)).containsEntry("status", "sent").containsEntry("channel", "app");
        assertThat(whatsappTo(n)).isZero();
        assertThat(smsTo(n)).isZero();
        assertThat(pushesTo(token)).isEqualTo(1);
        assertThat(push.sent().stream().filter(s -> s.token().equals(token)).findFirst().orElseThrow().title()).isEqualTo("Sai Clinic");

        // the Messages screen: in the patient's language, unread, then read
        var inbox = send("GET", "/api/patient/messages", patient(n), null);
        assertThat(inbox.status()).isEqualTo(200);
        assertThat(inbox.body().get("unread").asInt()).isEqualTo(1);
        JsonNode m = inbox.body().get("messages").get(0);
        assertThat(m.get("hospital").asString()).isEqualTo("Sai Clinic");
        assertThat(m.get("body").asString()).contains("11");
        assertThat(m.get("readAt").isNull()).isTrue();
        assertThat(send("POST", "/api/patient/messages/" + m.get("id").asString() + "/read", patient(n), null).status()).isEqualTo(200);
        assertThat(send("GET", "/api/patient/messages", patient(n), null).body().get("unread").asInt()).isZero();
    }

    @Test void aPatientSeesOnlyTheirOwnNumbersMessages() throws Exception {
        String mine = number(), other = number();
        registerApp(mine, "ExponentPushToken[own-" + mine + "]");
        registerApp(other, "ExponentPushToken[own-" + other + "]");
        awaitDone(queue(mine, "opd.token_issued", TOKEN));
        awaitDone(queue(other, "bill.receipt", Map.of("hospital", "Sai Clinic", "amount", "500", "bill", "AMR1/2627/000042")));
        var theirs = send("GET", "/api/patient/messages", patient(other), null).body().get("messages");
        assertThat(theirs.size()).isEqualTo(1);
        String theirId = theirs.get(0).get("id").asString();
        var mineNow = send("GET", "/api/patient/messages", patient(mine), null).body().get("messages");
        assertThat(mineNow.size()).isEqualTo(1);
        assertThat(mineNow.get(0).get("id").asString()).isNotEqualTo(theirId);
        assertThat(send("POST", "/api/patient/messages/" + theirId + "/read", patient(mine), null).status()).isEqualTo(404);
        assertThat(send("GET", "/api/patient/messages", "rita.reception", null).status()).isEqualTo(401);   // staff token is no patient token
        // the app role can change nothing in a message but read_at and push_status
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> {
            jdbc.sql("SELECT set_config('app.tenant_id', ?, true)").param(A.toString()).query(String.class).single();
            jdbc.sql("UPDATE app_message SET body = 'changed' WHERE id = ?::uuid").param(theirId).update();
        })).rootCause().hasMessageContaining("permission denied");
    }

    // ------------------------------------------------------------ no app: the hospital's choice

    @Test void withoutTheAppTheDefaultSendsNothing() {
        TestData.messageFallback(tx, jdbc, A, "NONE");
        String n = number();
        assertThat(awaitDone(queue(n, "opd.token_issued", TOKEN))).containsEntry("status", "skipped_no_app");
        assertThat(whatsappTo(n) + smsTo(n)).isZero();
    }

    @Test void withoutTheAppSmsOnlyWhenTheHospitalChoseSms() {
        TestData.messageFallback(tx, jdbc, A, "SMS");
        String n = number();
        assertThat(awaitDone(queue(n, "opd.token_issued", TOKEN))).containsEntry("status", "sent").containsEntry("channel", "sms");
        assertThat(whatsappTo(n)).isZero();
        assertThat(smsTo(n)).isEqualTo(1);
    }

    @Test void withoutTheAppWhatsAppThenSmsWhenTheHospitalChoseIt() {
        TestData.messageFallback(tx, jdbc, A, "WHATSAPP_SMS");
        String n = number();
        assertThat(awaitDone(queue(n, "opd.token_issued", TOKEN))).containsEntry("channel", "whatsapp");
        assertThat(whatsappTo(n)).isEqualTo(1);
    }

    @Test void loginCodesIgnoreTheAppAndTheSetting() throws Exception {
        TestData.messageFallback(tx, jdbc, A, "NONE");
        String n = number();
        registerApp(n, "ExponentPushToken[otp-" + n + "]");
        assertThat(awaitDone(queue(n, "otp.login", Map.of("code", "123456")))).containsEntry("channel", "whatsapp");
        assertThat(pushesTo("ExponentPushToken[otp-" + n + "]")).isZero();
    }

    @Test void requiredMessagesGoToTheAppAndThePaidChannel() throws Exception {
        TestData.messageFallback(tx, jdbc, A, "NONE");
        String n = number();
        registerApp(n, "ExponentPushToken[req-" + n + "]");
        UUID id = queue(n, "privacy.notice", Map.of("hospital", "Sai Clinic", "summary", "We keep your records for 3 years."));
        assertThat(awaitDone(id)).containsEntry("channel", "whatsapp");
        assertThat(pushesTo("ExponentPushToken[req-" + n + "]")).isEqualTo(1);
    }

    // ------------------------------------------------------------ devices

    @Test void signOutAndUninstallStopTheAppRoute() throws Exception {
        TestData.messageFallback(tx, jdbc, A, "NONE");
        String n = number(), gone = "ExponentPushToken[gone-" + n + "]";
        registerApp(n, gone);                                            // the fake answers DeviceNotRegistered
        assertThat(awaitDone(queue(n, "opd.token_issued", TOKEN))).containsEntry("channel", "app");   // still in the inbox
        assertThat(awaitDone(queue(n, "opd.turn_near", Map.of("hospital", "Sai Clinic", "token", "11", "ahead", "2", "room", "OPD 1"))))
            .containsEntry("status", "skipped_no_app");                  // the device was turned off

        String m = number(), token = "ExponentPushToken[out-" + m + "]";
        registerApp(m, token);
        assertThat(send("POST", "/api/patient/devices/unregister", patient(number()), Map.of("pushToken", token)).status()).isEqualTo(204);
        assertThat(awaitDone(queue(m, "opd.token_issued", TOKEN))).containsEntry("channel", "app");   // someone else cannot sign it out
        assertThat(send("POST", "/api/patient/devices/unregister", patient(m), Map.of("pushToken", token)).status()).isEqualTo(204);
        assertThat(awaitDone(queue(m, "bill.receipt", Map.of("hospital", "Sai Clinic", "amount", "1", "bill", "X"))))
            .containsEntry("status", "skipped_no_app");
    }

    @Test void badDevicesAreRefused() throws Exception {
        String n = number();
        assertThat(send("POST", "/api/patient/devices", patient(n), Map.of("pushToken", "not-a-token", "platform", "android")).raw())
            .contains("bad-push-token");
        assertThat(send("POST", "/api/patient/devices", patient(n), Map.of("pushToken", "ExponentPushToken[x1]", "platform", "web")).raw())
            .contains("bad-platform");
    }

    // ------------------------------------------------------------ the hospital setting

    @Test void onlyAdminsAndOwnersChangeTheSetting() throws Exception {
        assertThat(send("GET", "/api/settings/notifications", "rita.reception", null).status()).isEqualTo(403);
        assertThat(send("PUT", "/api/settings/notifications", "rita.reception", Map.of("fallback", "SMS")).status()).isEqualTo(403);
        var r = send("PUT", "/api/settings/notifications", "ajay.admin", Map.of("fallback", "SMS"));
        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        assertThat(send("GET", "/api/settings/notifications", "omkar.owner", null).body().get("fallback").asString()).isEqualTo("SMS");
        assertThat(send("PUT", "/api/settings/notifications", "ajay.admin", Map.of("fallback", "EMAIL")).status()).isEqualTo(400);
        send("PUT", "/api/settings/notifications", "ajay.admin", Map.of("fallback", "NONE"));
    }
}
