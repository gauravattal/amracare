package in.amracare.notification;

import in.amracare.shared.Lang;
import in.amracare.shared.UserError;
import in.amracare.support.DatabaseIT;
import in.amracare.support.TestData;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;

/**
 * DEV-011 end to end on a real database, with the fake WhatsApp and SMS gateways and real webhook HTTP calls.
 * Done-when: renders in 3 languages (TemplateCatalogTest) and a STOP reply blocks marketing (EC-64, below).
 */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "amracare.notifications.whatsapp.meta.app-secret=test-secret",
    "amracare.notifications.whatsapp.meta.verify-token=test-verify",
    "amracare.notifications.sms.webhook-secret=sms-secret"})
class NotificationsIT extends DatabaseIT {
    static final UUID A = TestData.TENANT_A;
    static final AtomicInteger next = new AtomicInteger(1000);

    @Autowired Notifications notifications;
    @Autowired TransactionTemplate tx;
    @Autowired FakeWhatsAppGateway whatsapp;
    @Autowired FakeSmsGateway sms;
    @Autowired JdbcClient jdbc;
    @LocalServerPort int port;
    final HttpClient http = HttpClient.newHttpClient();

    @BeforeEach void seed() { TestData.ensureSeeded(); TestData.messageFallback(tx, jdbc, A, "WHATSAPP_SMS"); }   // no app: the DEV-011 paid order

    /** A fresh number per test, so opt-outs and throttling never leak between tests. */
    static String phone() { return "+9198" + String.format("%08d", next.incrementAndGet()); }

    QueuedNotification send(String phone, Lang lang, String template, Map<String, String> params, String dedup) {
        return tx.execute(s -> notifications.send(new NotificationRequest(A, null, phone, lang, template, params, dedup)));
    }
    Map<String, Object> row(UUID id) {
        return tx.execute(s -> { jdbc.sql("SELECT set_config('app.tenant_id', ?, true)").param(A.toString()).query(String.class).single();
            return jdbc.sql("SELECT status, channel, fallback_reason, provider_id FROM notification_message WHERE id = ?").param(id).query().singleRow(); });
    }
    void awaitStatus(UUID id, String status) {
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(row(id).get("status")).isEqualTo(status));
    }
    static final Map<String, String> TOKEN = Map.of("hospital", "Sai Clinic", "token", "11", "doctor", "Dr. Deshmukh");
    static final Map<String, String> CAMP = Map.of("hospital", "Sai Clinic", "date", "20 Dec");

    HttpResponse<String> whatsappWebhook(String json, String secret) throws Exception {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/webhooks/whatsapp"))
            .header("Content-Type", "application/json").header("X-Hub-Signature-256", WebhookSignature.sign(secret, body))
            .POST(HttpRequest.BodyPublishers.ofByteArray(body)).build(), HttpResponse.BodyHandlers.ofString());
    }
    HttpResponse<String> whatsappReply(String phone, String text) throws Exception {
        return whatsappWebhook("{\"entry\":[{\"changes\":[{\"value\":{\"messages\":[{\"from\":\"" + phone.substring(1)
            + "\",\"type\":\"text\",\"text\":{\"body\":\"" + text + "\"}}]}}]}]}", "test-secret");
    }
    HttpResponse<String> whatsappStatus(String providerId, String status, int code) throws Exception {
        String errors = code == 0 ? "" : ",\"errors\":[{\"code\":" + code + "}]";
        return whatsappWebhook("{\"entry\":[{\"changes\":[{\"value\":{\"statuses\":[{\"id\":\"" + providerId + "\",\"status\":\"" + status + "\"" + errors + "}]}}]}]}", "test-secret");
    }
    HttpResponse<String> smsReply(String phone, String text, String secret) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/webhooks/sms/inbound"))
            .header("Content-Type", "application/json").header("X-Webhook-Secret", secret)
            .POST(HttpRequest.BodyPublishers.ofString("{\"from\":\"" + phone + "\",\"text\":\"" + text + "\"}")).build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test void tokenMessageGoesByWhatsAppInMarathi() {
        String p = phone();
        var q = send(p, Lang.MR, "opd.token_issued", TOKEN, null);
        assertThat(q.status()).isEqualTo("queued");
        awaitStatus(q.id(), "sent");
        assertThat(whatsapp.sent()).anySatisfy(s -> {
            assertThat(s.to()).isEqualTo(p);
            assertThat(s.template()).isEqualTo("amracare_token_issued");
            assertThat(s.lang()).isEqualTo("mr");
            assertThat(s.params()).containsExactly("Sai Clinic", "11", "Dr. Deshmukh");
        });
        assertThat(row(q.id())).containsEntry("channel", "whatsapp");
    }

    @Test void numberWithoutWhatsAppGetsAnSmsInItsLanguage() {          // EC-63
        String p = phone();
        whatsapp.notOnWhatsApp(p);
        var q = send(p, Lang.HI, "opd.token_issued", TOKEN, null);
        awaitStatus(q.id(), "sent");
        assertThat(row(q.id())).containsEntry("channel", "sms").containsEntry("fallback_reason", "not-on-whatsapp");
        assertThat(sms.sent()).anySatisfy(s -> {
            assertThat(s.to()).isEqualTo(p);
            assertThat(s.text()).isEqualTo("Sai Clinic: Dr. Deshmukh के लिए आपका टोकन नंबर 11 है। आपकी बारी नज़दीक आने पर हम संदेश भेजेंगे।");
            assertThat(s.unicode()).isTrue();
            assertThat(s.dltTemplateId()).isEqualTo("TBD-token-issued");
        });
    }

    @Test void whatsAppFailingLaterAlsoFallsBackToSms() throws Exception {   // EC-63, failure reported by webhook
        String p = phone();
        var q = send(p, Lang.EN, "bill.receipt", Map.of("hospital", "Sai Clinic", "amount", "500", "bill", "AMR1/2627/000042"), null);
        awaitStatus(q.id(), "sent");
        String waId = (String) row(q.id()).get("provider_id");
        assertThat(whatsappStatus(waId, "failed", 131026).statusCode()).isEqualTo(200);
        assertThat(row(q.id())).containsEntry("channel", "sms").containsEntry("fallback_reason", "whatsapp-131026");
        assertThat(sms.sent()).anySatisfy(s -> assertThat(s.text()).isEqualTo("Sai Clinic: payment of Rs 500 received for bill AMR1/2627/000042. Thank you."));
    }

    @Test void stopBlocksMarketingButNotCodesAndStartUndoesIt() throws Exception {   // EC-64
        String p = phone();
        assertThat(whatsappReply(p, "STOP").statusCode()).isEqualTo(200);

        var camp = send(p, Lang.MR, "camp.invite", CAMP, null);
        awaitStatus(camp.id(), "skipped_opt_out");
        assertThat(whatsapp.sent()).noneMatch(s -> s.to().equals(p));
        assertThat(sms.sent()).noneMatch(s -> s.to().equals(p));       // STOP on WhatsApp blocks marketing on SMS too

        var otp = send(p, Lang.MR, "otp.login", Map.of("code", "482913"), null);
        awaitStatus(otp.id(), "sent");
        assertThat(row(otp.id())).containsEntry("channel", "whatsapp");   // codes are always sent

        var token = send(p, Lang.MR, "opd.token_issued", TOKEN, null);
        awaitStatus(token.id(), "sent");
        assertThat(row(token.id())).containsEntry("channel", "sms");      // service messages skip only the stopped channel

        assertThat(whatsappReply(p, "START").statusCode()).isEqualTo(200);
        var again = send(p, Lang.MR, "camp.invite", CAMP, null);
        awaitStatus(again.id(), "sent");
    }

    @Test void marathiStopWordBySmsWorks() throws Exception {
        String p = phone();
        assertThat(smsReply(p, "थांबवा", "sms-secret").body()).contains("opted-out");
        var camp = send(p, Lang.EN, "camp.invite", CAMP, null);
        awaitStatus(camp.id(), "skipped_opt_out");
        assertThat(smsReply(p, "STOP", "wrong").statusCode()).isEqualTo(401);
    }

    @Test void queueMessagesAreLimitedToOnePerTenMinutes() {             // EC-65
        String p = phone();
        var params = Map.of("hospital", "Sai Clinic", "token", "11", "ahead", "2", "room", "OPD 2");
        var first = send(p, Lang.EN, "opd.turn_near", params, null);
        var second = send(p, Lang.EN, "opd.turn_near", Map.of("hospital", "Sai Clinic", "token", "11", "ahead", "1", "room", "OPD 2"), null);
        assertThat(first.status()).isEqualTo("queued");
        assertThat(second.status()).isEqualTo("skipped_throttled");
        awaitStatus(first.id(), "sent");
        assertThat(whatsapp.sent().stream().filter(s -> s.to().equals(p)).count()).isEqualTo(1);
    }

    @Test void sameDedupKeySendsOnce() {
        String p = phone(), key = "token-issued:" + UUID.randomUUID();
        var a = send(p, Lang.EN, "opd.token_issued", TOKEN, key);
        var b = send(p, Lang.EN, "opd.token_issued", TOKEN, key);
        assertThat(b.id()).isEqualTo(a.id());
        awaitStatus(a.id(), "sent");
        assertThat(whatsapp.sent().stream().filter(s -> s.to().equals(p)).count()).isEqualTo(1);
    }

    @Test void deliveryStatusOnlyMovesForward() throws Exception {
        String p = phone();
        var q = send(p, Lang.EN, "otp.login", Map.of("code", "111222"), null);
        awaitStatus(q.id(), "sent");
        String waId = (String) row(q.id()).get("provider_id");
        whatsappStatus(waId, "read", 0);
        whatsappStatus(waId, "delivered", 0);       // arrives late
        assertThat(row(q.id())).containsEntry("status", "read");
    }

    @Test void webhookSecurity() throws Exception {
        assertThat(whatsappWebhook("{\"entry\":[]}", "not-the-secret").statusCode()).isEqualTo(401);
        var ok = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port
            + "/api/webhooks/whatsapp?hub.mode=subscribe&hub.verify_token=test-verify&hub.challenge=12345")).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(ok.statusCode()).isEqualTo(200);
        assertThat(ok.body()).isEqualTo("12345");
        var bad = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port
            + "/api/webhooks/whatsapp?hub.mode=subscribe&hub.verify_token=guess&hub.challenge=1")).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(bad.statusCode()).isEqualTo(403);
    }

    @Test void badInputIsRefusedBeforeAnythingIsSaved() {
        assertThatThrownBy(() -> send("0721 26622", Lang.EN, "otp.login", Map.of("code", "1"), null))
            .isInstanceOfSatisfying(UserError.class, e -> assertThat(e.code()).isEqualTo("bad-phone"));
        assertThatThrownBy(() -> send(phone(), Lang.EN, "no.such", Map.of(), null))
            .isInstanceOfSatisfying(UserError.class, e -> assertThat(e.code()).isEqualTo("unknown-template"));
        assertThatThrownBy(() -> send(phone(), Lang.EN, "otp.login", Map.of(), null)).isInstanceOf(IllegalArgumentException.class);
    }
}
