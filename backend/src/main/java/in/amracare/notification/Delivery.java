package in.amracare.notification;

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
 * Order: WhatsApp, then SMS.
 *   - MARKETING to a number that said STOP on any channel is not sent at all (EC-64)
 *   - a channel the number has opted out of is skipped for SERVICE messages (EC-64)
 *   - NotDeliverable on WhatsApp falls through to SMS, recording why (EC-63)
 *   - Rejected stops: status failed
 *   - nothing sent because of opt-outs: status skipped_opt_out
 */
@Component
class Delivery {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final JdbcClient jdbc;
    private final TemplateCatalog templates;
    private final OptOuts optOuts;
    private final WhatsAppGateway whatsapp;
    private final SmsGateway sms;

    Delivery(JdbcClient jdbc, TemplateCatalog templates, OptOuts optOuts, WhatsAppGateway whatsapp, SmsGateway sms) {
        this.jdbc = jdbc; this.templates = templates; this.optOuts = optOuts; this.whatsapp = whatsapp; this.sms = sms;
    }

    @ApplicationModuleListener
    void on(NotificationQueued e) { deliver(e.tenantId(), e.messageId()); }

    record Row(UUID id, IndianMobile phone, Template template, Lang lang, Map<String, String> params, String status, String channel) {}

    Row load(UUID messageId) {
        return jdbc.sql("SELECT * FROM notification_message WHERE id = ? FOR UPDATE").param(messageId).query((rs, n) -> new Row(
                rs.getObject("id", UUID.class), new IndianMobile(rs.getString("phone")),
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
        send(tenantId, m, List.of(Channel.WHATSAPP, Channel.SMS), null);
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
        if (m.template().category() == Category.MARKETING && optOuts.optedOutAnywhere(m.phone())) {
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
