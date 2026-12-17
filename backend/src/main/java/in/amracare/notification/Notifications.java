package in.amracare.notification;

import in.amracare.shared.Lang;
import in.amracare.shared.Ids;
import in.amracare.shared.IndianMobile;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.util.Optional;
import java.util.UUID;

/**
 * The module's API. Call send(...) inside the transaction of the thing the message is about:
 *
 *   notifications.send(new NotificationRequest(tenantId, patientId, patient.phone(), Lang.MR, "opd.token_issued",
 *       Map.of("hospital", "Sai Clinic", "token", "11", "doctor", "Dr. Deshmukh"), "token-issued:" + visitId));
 *
 * The message is saved as "queued" and delivered after commit (Delivery: the patient app first, which is free; without
 * the app, what the hospital chose in NotificationSettings: nothing, SMS, or WhatsApp then SMS; login codes always
 * WhatsApp then SMS),
 * so a rolled-back visit sends nothing and a slow provider never holds up the counter.
 */
@Service
public class Notifications {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final JdbcClient jdbc;
    private final TemplateCatalog templates;
    private final ApplicationEventPublisher events;

    Notifications(JdbcClient jdbc, TemplateCatalog templates, ApplicationEventPublisher events) {
        this.jdbc = jdbc; this.templates = templates; this.events = events;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public QueuedNotification send(NotificationRequest r) {
        Template t = templates.find(r.templateCode())
            .orElseThrow(() -> new UserError("unknown-template", "There is no message template called " + r.templateCode() + "."));
        IndianMobile phone = IndianMobile.parse(r.phone())
            .orElseThrow(() -> new UserError("bad-phone", "The mobile number is not a valid Indian mobile number."));
        if (r.lang() == null) throw new IllegalArgumentException("lang is required");
        t.render(r.lang(), r.params());                       // checks the parameters now, not after commit
        TenantScope.apply(jdbc, r.tenantId());

        if (r.dedupKey() != null) {
            Optional<QueuedNotification> existing = byDedupKey(r);
            if (existing.isPresent()) return existing.get();
        }

        String status = isThrottled(r, t, phone) ? "skipped_throttled" : "queued";
        UUID id = Ids.newId();
        int inserted = jdbc.sql("""
                INSERT INTO notification_message
                  (id, tenant_id, patient_id, phone, template_code, language, category, params, dedup_key, throttle_group, status)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?)
                ON CONFLICT (tenant_id, dedup_key) DO NOTHING""")
            .params(id, r.tenantId(), r.patientId(), phone.e164(), t.code(), r.lang().code(), t.category().code(),
                    JSON.writeValueAsString(r.params()), r.dedupKey(), t.throttleGroup(), status)
            .update();
        if (inserted == 0) return byDedupKey(r).orElseThrow();   // a parallel request with the same key won
        if (status.equals("queued")) events.publishEvent(new NotificationQueued(id, r.tenantId()));
        return new QueuedNotification(id, status);
    }

    /** Current status of a message: queued, sent, delivered, read, failed, skipped_opt_out, skipped_throttled or skipped_no_app. */
    @Transactional
    public Optional<String> status(UUID tenantId, UUID messageId) {
        TenantScope.apply(jdbc, tenantId);
        return jdbc.sql("SELECT status FROM notification_message WHERE id = ?").param(messageId).query(String.class).optional();
    }

    private Optional<QueuedNotification> byDedupKey(NotificationRequest r) {
        return jdbc.sql("SELECT id, status FROM notification_message WHERE tenant_id = ? AND dedup_key = ?")
            .params(r.tenantId(), r.dedupKey())
            .query((rs, n) -> new QueuedNotification(rs.getObject("id", UUID.class), rs.getString("status"))).optional();
    }

    /** EC-65: at most one message of a throttle group per phone per throttleMinutes, per hospital. */
    private boolean isThrottled(NotificationRequest r, Template t, IndianMobile phone) {
        if (t.throttleGroup() == null || t.throttleMinutes() <= 0) return false;
        return jdbc.sql("""
                SELECT count(*) FROM notification_message
                WHERE tenant_id = ? AND phone = ? AND throttle_group = ?
                  AND status IN ('queued', 'sent', 'delivered', 'read')
                  AND created_at > now() - make_interval(mins => ?)""")
            .params(r.tenantId(), phone.e164(), t.throttleGroup(), t.throttleMinutes())
            .query(Long.class).single() > 0;
    }
}
