package in.amracare.notification;

import in.amracare.audit.AuditLog;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.tenancy.TenantScope;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.UUID;

/**
 * DEV-026A: what a hospital pays for when a patient has no app (table notification_setting, one row per hospital).
 *   NONE          nothing is sent; staff tell the patient (default: no cost)
 *   SMS           SMS only
 *   WHATSAPP_SMS  WhatsApp, then SMS if WhatsApp cannot carry it (the DEV-011 behaviour)
 * Login codes (OTP) and REQUIRED messages ignore this: they always use the paid channels.
 */
@Service
public class NotificationSettings {
    public enum Fallback { NONE, SMS, WHATSAPP_SMS }
    public record Setting(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Fallback fallback,
                          @Schema(description = "who last changed it; null when never changed") String updatedBy) {}

    private final JdbcClient jdbc;
    private final AuditLog audit;

    NotificationSettings(JdbcClient jdbc, AuditLog audit) { this.jdbc = jdbc; this.audit = audit; }

    /** For delivery, inside a transaction where the tenant is already set. */
    public Fallback fallback(UUID tenantId) {
        return jdbc.sql("SELECT fallback FROM notification_setting WHERE tenant_id = ?").param(tenantId)
            .query(String.class).optional().map(Fallback::valueOf).orElse(Fallback.NONE);
    }

    @Transactional
    public Setting get(CurrentUser user, UUID branch) {
        Access.require(user, Permission.SETTINGS_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return jdbc.sql("SELECT fallback, updated_by FROM notification_setting WHERE tenant_id = ?").param(user.tenantId())
            .query((rs, n) -> new Setting(Fallback.valueOf(rs.getString(1)), rs.getString(2))).optional()
            .orElse(new Setting(Fallback.NONE, null));
    }

    @Transactional
    public Setting set(CurrentUser user, UUID branch, Fallback fallback) {
        Access.require(user, Permission.SETTINGS_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        Fallback before = fallback(user.tenantId());
        jdbc.sql("""
            INSERT INTO notification_setting (tenant_id, fallback, updated_by) VALUES (?, ?, ?)
            ON CONFLICT (tenant_id) DO UPDATE SET fallback = excluded.fallback, updated_by = excluded.updated_by, updated_at = now()""")
            .params(user.tenantId(), fallback.name(), user.userId()).update();
        audit.record("notification-setting.changed", "notification_setting", user.tenantId(), branch,
            Map.of("from", before.name(), "to", fallback.name()));
        return new Setting(fallback, user.userId());
    }
}
