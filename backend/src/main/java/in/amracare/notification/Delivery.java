package in.amracare.notification;

import in.amracare.shared.Ids;
import in.amracare.shared.Lang;
import in.amracare.shared.IndianMobile;
import in.amracare.tenancy.TenantScope;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Delivers queued messages after the sender's transaction commits (Modulith listener: asynchronous, own transaction,
 * retried from the outbox if a gateway throws).
 *
 * App first (DEV-026A, free): if the number has the patient app signed in (PatientDevices), SERVICE and MARKETING
 * messages go only to the app: a row in app_message (the Messages screen) and a phone notification (PushGateway);
 * status sent, channel app. Without the app, the hospital's NotificationSettings decide: NONE → skipped_no_app,
 * SMS → SMS only, WHATSAPP_SMS → the paid order below. OTP always takes the paid order (a login code cannot wait for
 * a login); REQUIRED takes the paid order and is also put in the app.
 *
 * Paid order: WhatsApp, then SMS.
 *   - MARKETING to a number that said STOP on any channel is not sent at all, not even to the app (EC-64)
 *   - a channel the number has opted out of is skipped for SERVICE messages (EC-64)
 *   - NotDeliverable on WhatsApp falls through to SMS, recording why (EC-63)
 *   - Rejected stops: status failed
 *   - nothing sent because of opt-outs: status skipped_opt_out
 */
@Component
class Delivery {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final List<Channel> PAID = List.of(Channel.WHATSAPP, Channel.SMS);
    private final JdbcClient jdbc;
    private final TemplateCatalog templates;
    private final OptOuts optOuts;
    private final WhatsAppGateway whatsapp;
    private final SmsGateway sms;
    private final PatientDevices devices;
    private final PushGateway push;
    private final NotificationSettings settings;

    Delivery(JdbcClient jdbc, TemplateCatalog templates, OptOuts optOuts, WhatsAppGateway whatsapp, SmsGateway sms,
             PatientDevices devices, PushGateway push, NotificationSettings settings) {
        this.jdbc = jdbc; this.templates = templates; this.optOuts = optOuts; this.whatsapp = whatsapp; this.sms = sms;
        this.devices = devices; this.push = push; this.settings = settings;
    }

    @ApplicationModuleListener
    void on(NotificationQueued e) { deliver(e.tenantId(), e.messageId()); }

    record Row(UUID id, UUID patientId, IndianMobile phone, Template template, Lang lang, Map<String, String> params,
               String status, String channel) {}

    Row load(UUID messageId) {
        return jdbc.sql("SELECT * FROM notification_message WHERE id = ? FOR UPDATE").param(messageId).query((rs, n) -> new Row(
                rs.getObject("id", UUID.class), rs.getObject("patient_id", UUID.class), new IndianMobile(rs.getString("phone")),
                templates.find(rs.getString("template_code")).orElseThrow(), Lang.of(rs.getString("language")),
                JSON.readValue(rs.getString("params"), new TypeReference<Map<String, String>>() {}),
                rs.getString("status"), rs.getString("channel")))
            .single();
    }

    @Transactional
    void deliver(UUID tenantId, UUID messageId) {
        TenantScope.apply(jdbc, tenantId);
        Row m = load(messageId);
        if (!m.status().equals("queued")) return;                 // already handled (retry after success)
        Category cat = m.template().category();
        if (cat == Category.OTP) { send(tenantId, m, PAID, null); return; }
        if (m.patientId() != null && jdbc.sql("SELECT deceased_at IS NOT NULL FROM patient WHERE id = ?").param(m.patientId())
                .query(Boolean.class).optional().orElse(false)) {   // DEV-059 (EC-34): queued before the death, not sent after it
            update(m.id(), "skipped_deceased", null, null, null, null);
            return;
        }
        if (cat == Category.MARKETING && optOuts.optedOutAnywhere(m.phone())) {
            update(m.id(), "skipped_opt_out", null, null, null, null);
            return;
        }
        if (consentBlocks(m)) {                                   // DEV-045: consent withdrawn (or offers never agreed)
            update(m.id(), "skipped_opt_out", null, null, null, null);
            return;
        }
        List<PatientDevices.Device> phones = devices.active(m.phone());
        if (!phones.isEmpty()) {
            UUID inboxId = toApp(tenantId, m, phones);
            if (cat != Category.REQUIRED) { update(m.id(), "sent", Channel.APP, inboxId.toString(), null, null); return; }
        }
        if (cat == Category.REQUIRED) { send(tenantId, m, PAID, null); return; }
        switch (settings.fallback(tenantId)) {
            case NONE -> update(m.id(), "skipped_no_app", null, null, "no-app", null);
            case SMS -> send(tenantId, m, List.of(Channel.SMS), "no-app");
            case WHATSAPP_SMS -> send(tenantId, m, PAID, null);
        }
    }

    /**
     * Puts the message in the app inbox and sends a phone notification to each signed-in phone. A push that fails is
     * only noted (push_status): the message is already in the inbox. An uninstalled app turns its device off.
     */
    private UUID toApp(UUID tenantId, Row m, List<PatientDevices.Device> phones) {
        String named = m.params().get("hospital");
        String hospital = named != null && !named.isBlank() ? named
            : jdbc.sql("SELECT name FROM tenant WHERE id = ?").param(tenantId).query(String.class).single();
        String body = m.template().render(m.lang(), m.params());
        UUID id = jdbc.sql("""
                INSERT INTO app_message (id, tenant_id, notification_id, patient_id, phone, hospital, template_code, category, body)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (notification_id) DO NOTHING RETURNING id""")
            .params(Ids.newId(), tenantId, m.id(), m.patientId(), m.phone().e164(), hospital, m.template().code(),
                m.template().category().name().toLowerCase(), body)
            .query(UUID.class).optional()
            .orElseGet(() -> jdbc.sql("SELECT id FROM app_message WHERE notification_id = ?").param(m.id()).query(UUID.class).single());
        String pushStatus;
        try {
            List<PushGateway.Push> pushes = phones.stream().map(d -> new PushGateway.Push(d.pushToken(), m.phone().e164(),
                hospital, body, Map.of("type", "message", "id", id.toString()))).toList();
            List<PushGateway.Result> results = push.send(pushes);
            int ok = 0;
            for (int i = 0; i < results.size(); i++) {
                switch (results.get(i)) {
                    case PushGateway.Result.Ok o -> ok++;
                    case PushGateway.Result.Gone g -> devices.disable(pushes.get(i).token(), g.reason());
                    case PushGateway.Result.Failed f -> { }
                }
            }
            pushStatus = ok > 0 ? "sent" : "not-sent";
        } catch (RuntimeException e) {
            pushStatus = "error";                                 // network or Expo down: the inbox still has it
        }
        jdbc.sql("UPDATE app_message SET push_status = ? WHERE id = ?").params(pushStatus, id).update();
        return id;
    }

    /**
     * DEV-045 (handbook 9ac): the patient's consent at this hospital, from the privacy module's ledger. Service
     * messages stop once MESSAGES is withdrawn; offers (MARKETING) go only after OFFERS was given. OTP and REQUIRED
     * messages are not consent-based. Runs inside the message's tenant scope.
     */
    boolean consentBlocks(Row m) {
        if (m.patientId() == null) return false;
        Category c = m.template().category();
        if (c != Category.SERVICE && c != Category.MARKETING) return false;
        String latest = jdbc.sql("SELECT action FROM consent_event WHERE patient_id = ? AND purpose = ? ORDER BY seq DESC LIMIT 1")
            .params(m.patientId(), c == Category.SERVICE ? "MESSAGES" : "OFFERS").query(String.class).optional().orElse(null);
        return c == Category.SERVICE ? "WITHDRAWN".equals(latest) : !"GIVEN".equals(latest);
    }

    /** Called by the WhatsApp webhook when a message WhatsApp accepted later fails as undeliverable (EC-63). */
    @Transactional
    void fallBackToSms(UUID tenantId, UUID messageId, String reason) {
        TenantScope.apply(jdbc, tenantId);
        Row m = load(messageId);
        if (!"whatsapp".equals(m.channel())) return;              // already on SMS, nothing more to try
        send(tenantId, m, List.of(Channel.SMS), reason);
    }

    private void send(UUID tenantId, Row m, List<Channel> order, String reasonSoFar) {
        String fallback = reasonSoFar;
        if ((m.template().category() == Category.MARKETING && optOuts.optedOutAnywhere(m.phone())) || consentBlocks(m)) {
            update(m.id(), "skipped_opt_out", null, null, fallback, null);
            return;
        }
        int optedOut = 0;
        for (Channel ch : order) {
            if (m.template().category().blockedByOptOut() && optOuts.optedOut(m.phone(), ch)) { optedOut++; continue; }
            SendResult r = switch (ch) {
                case WHATSAPP -> whatsapp.sendTemplate(m.phone(), m.template().whatsappName(), m.lang(),
                        m.template().whatsappParams().stream().map(m.params()::get).toList());
                case SMS -> sms.send(m.phone(), m.template().render(m.lang(), m.params()), m.template().smsDltTemplateId(), m.lang() != Lang.EN);
                case APP -> throw new IllegalArgumentException("the app is not a paid channel");
            };
            switch (r) {
                case SendResult.Accepted a -> {
                    update(m.id(), "sent", ch, a.providerId(), fallback, null);
                    jdbc.sql("INSERT INTO notification_ref (provider_id, tenant_id, message_id, channel) VALUES (?, ?, ?, ?)")
                        .params(a.providerId(), tenantId, m.id(), ch.code()).update();
                    return;
                }
                case SendResult.NotDeliverable n -> fallback = n.reason();
                case SendResult.Rejected rj -> { update(m.id(), "failed", ch, null, fallback, rj.reason()); return; }
            }
        }
        if (optedOut == order.size()) update(m.id(), "skipped_opt_out", null, null, fallback, null);
        else update(m.id(), "failed", null, null, fallback, "no channel could deliver it");
    }

    private void update(UUID id, String status, Channel ch, String providerId, String fallback, String error) {
        jdbc.sql("""
                UPDATE notification_message SET status = ?, channel = coalesce(?, channel), provider_id = coalesce(?, provider_id),
                       fallback_reason = ?, error = ?, updated_at = now() WHERE id = ?""")
            .params(status, ch == null ? null : ch.code(), providerId, fallback, error, id).update();
    }
}
