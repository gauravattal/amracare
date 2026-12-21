package in.amracare.staff;

import in.amracare.audit.AuditLog;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * DEV-021 (handbook 9ah): the invitation link. Found by its code alone (policy staff_invite_by_code), then everything
 * happens inside its hospital. Choosing the password turns the login on; the link then stops working.
 */
@Service
public class StaffJoin {
    private final JdbcClient jdbc;
    private final StaffDirectory directory;
    private final AuditLog audit;
    private final Clock clock;
    final String publicUrl;

    StaffJoin(JdbcClient jdbc, StaffDirectory directory, AuditLog audit, Clock clock,
              @Value("${amracare.links.public-url:http://localhost:5173}") String publicUrl) {
        this.jdbc = jdbc; this.directory = directory; this.audit = audit; this.clock = clock; this.publicUrl = publicUrl.replaceAll("/$", "");
    }

    /** What the page shows: whose login, at which hospital, in which language. */
    public record Invite(UUID id, UUID tenantId, UUID staffId, String userId, String hospital, String fullName, String username, String lang) {}

    private Optional<Invite> find(String code, boolean lock) {
        if (code == null || !code.matches("[A-Za-z0-9_-]{32}")) return Optional.empty();
        jdbc.sql("SELECT set_config('app.invite_code', ?, true)").param(Staff.sha256(code)).query(String.class).single();
        var found = jdbc.sql("SELECT id, tenant_id, staff_id, lang, expires_at, used_at FROM staff_invite WHERE code_hash = current_setting('app.invite_code')")
            .query((rs, n) -> new Object[]{rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class), rs.getString(4),
                rs.getTimestamp(5).toInstant(), rs.getTimestamp(6)}).optional();
        jdbc.sql("SELECT set_config('app.invite_code', '', true)").query(String.class).single();
        if (found.isEmpty() || found.get()[5] != null || !clock.instant().isBefore((Instant) found.get()[4])) return Optional.empty();
        var f = found.get();
        TenantScope.apply(jdbc, (UUID) f[1]);
        if (lock) jdbc.sql("SELECT id FROM staff_invite WHERE id = ? FOR UPDATE").param(f[0]).query(UUID.class).single();
        return jdbc.sql("""
                SELECT s.user_id, s.full_name, s.username, s.status, t.name FROM staff_member s JOIN tenant t ON t.id = s.tenant_id WHERE s.id = ?""")
            .param(f[2]).query((rs, n) -> rs.getString(4).equals("DISABLED") ? null
                : new Invite((UUID) f[0], (UUID) f[1], (UUID) f[2], rs.getString(1), rs.getString(5), rs.getString(2), rs.getString(3), (String) f[3]))
            .optional();
    }

    @Transactional
    public Optional<Invite> open(String code) { return find(code, false); }

    /** Sets the password; a refusal (too short, the login name, not the same twice, the realm's policy) keeps the link. */
    @Transactional
    public Invite choose(String code, String password, String again) {
        Invite i = find(code, true).orElseThrow(() -> new UserError("join-link-gone", "This link does not work any more."));
        if (password == null || password.length() < 10 || password.equalsIgnoreCase(i.username()))
            throw new UserError("weak-password", "Use at least 10 characters, not the login name.");
        if (!password.equals(again)) throw new UserError("passwords-differ", "The two passwords are not the same.");
        directory.setPassword(i.userId(), password);
        directory.setEnabled(i.userId(), true);
        Timestamp now = Timestamp.from(clock.instant());
        jdbc.sql("UPDATE staff_invite SET used_at = ? WHERE id = ?").params(now, i.id()).update();
        int joined = jdbc.sql("UPDATE staff_member SET status = 'ACTIVE', joined_at = coalesce(joined_at, ?) WHERE id = ? AND status <> 'DISABLED'")
            .params(now, i.staffId()).update();
        if (joined == 0) throw new UserError("join-link-gone", "This link does not work any more.");
        audit.recordSystem(i.tenantId(), "join", "staff.password_set", "staff_member", i.staffId(), Map.of("by", i.fullName(), "username", i.username()));
        return i;
    }
}
