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
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.springframework.beans.factory.ObjectProvider;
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
    private final ObjectProvider<Clock> clock;   // the application clock (tests move it); EC-65 windows use it

    Notifications(JdbcClient jdbc, TemplateCatalog templates, ApplicationEventPublisher events, ObjectProvider<Clock> clock) {
        this.jdbc = jdbc; this.templates = templates; this.events = events; this.clock = clock;
    }

    private Instant now() { return clock.getIfAvailable(Clock::systemUTC).instant(); }

    /**
     * EC-65, DEV-028: would a message of this template to this phone be throttled now? Lets a caller hold back a
     * message it can send later (the queue's "your turn is near") instead of losing it.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean throttledNow(UUID tenantId, String phone, String templateCode) {
        Template t = templates.find(templateCode).orElseThrow();
        IndianMobile p = IndianMobile.parse(phone).orElse(null);
        if (p == null) return false;
        TenantScope.apply(jdbc, tenantId);
        return isThrottled(tenantId, t, p);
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

        String status = deceased(r.patientId(), t) ? "skipped_deceased"     // DEV-059 (EC-34): nothing more for a patient who died
            : isThrottled(r.tenantId(), t, phone) ? "skipped_throttled" : "queued";
        UUID id = Ids.newId();
        int inserted = jdbc.sql("""
                INSERT INTO notification_message
                  (id, tenant_id, patient_id, phone, template_code, language, category, params, dedup_key, throttle_group, status, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?)
                ON CONFLICT (tenant_id, dedup_key) DO NOTHING""")
            .params(id, r.tenantId(), r.patientId(), phone.e164(), t.code(), r.lang().code(), t.category().code(),
                    JSON.writeValueAsString(r.params()), r.dedupKey(), t.throttleGroup(), status, Timestamp.from(now()))
            .update();
        if (inserted == 0) return byDedupKey(r).orElseThrow();   // a parallel request with the same key won
        if (status.equals("queued")) events.publishEvent(new NotificationQueued(id, r.tenantId()));
        return new QueuedNotification(id, status);
    }

    /** Current status of a message: queued, sent, delivered, read, failed, skipped_opt_out, skipped_throttled, skipped_no_app or skipped_deceased. */
    @Transactional
    public Optional<String> status(UUID tenantId, UUID messageId) {
        TenantScope.apply(jdbc, tenantId);
        return jdbc.sql("SELECT status FROM notification_message WHERE id = ?").param(messageId).query(String.class).optional();
    }

    /** DEV-059: a message for a patient recorded as deceased is never sent (sign-in codes are not for a patient and still go). */
    boolean deceased(UUID patientId, Template t) {
        if (patientId == null || t.category() == Category.OTP) return false;
        return jdbc.sql("SELECT deceased_at IS NOT NULL FROM patient WHERE id = ?").param(patientId).query(Boolean.class).optional().orElse(false);
    }

    private Optional<QueuedNotification> byDedupKey(NotificationRequest r) {
        return jdbc.sql("SELECT id, status FROM notification_message WHERE tenant_id = ? AND dedup_key = ?")
            .params(r.tenantId(), r.dedupKey())
            .query((rs, n) -> new QueuedNotification(rs.getObject("id", UUID.class), rs.getString("status"))).optional();
    }

    /**
     * EC-65: at most one message of a throttle group per phone per throttleMinutes, per hospital. Measured on the
     * application clock (created_at is written from it), so tests can move time.
     */
    private boolean isThrottled(UUID tenantId, Template t, IndianMobile phone) {
        if (t.throttleGroup() == null || t.throttleMinutes() <= 0) return false;
        Instant now = now();
        return jdbc.sql("""
                SELECT count(*) FROM notification_message
                WHERE tenant_id = ? AND phone = ? AND throttle_group = ?
                  AND status IN ('queued', 'sent', 'delivered', 'read')
                  AND created_at > ? AND created_at <= ?""")
            .params(tenantId, phone.e164(), t.throttleGroup(),
                Timestamp.from(now.minus(Duration.ofMinutes(t.throttleMinutes()))), Timestamp.from(now))
            .query(Long.class).single() > 0;
    }
}
