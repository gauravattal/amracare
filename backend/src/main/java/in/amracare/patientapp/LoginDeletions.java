package in.amracare.patientapp;

import in.amracare.audit.AuditLog;
import in.amracare.identity.*;
import in.amracare.shared.Ids;
import in.amracare.shared.UserError;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** DEV-090 (handbook 9bg): a patient asks from the app for their AmraCare login to be deleted; operations do it. */
@Service
public class LoginDeletions {
    @Schema(name = "LoginDeletionAsk")
    public record Ask(@Size(max = 300) String reason) {}
    @Schema(name = "LoginDeletionAsked", description = "Done within 30 days; hospital records are kept by each hospital as the law requires")
    public record Asked(@NotNull Instant requestedAt) {}
    @Schema(name = "LoginDeletion")
    public record Row(@NotNull UUID id, @NotNull String phone, String reason, @NotNull Instant requestedAt, Instant doneAt, String doneName, String note) {}
    @Schema(name = "LoginDeletionDone")
    public record Done(@Size(max = 300) String note) {}

    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final Clock clock;

    LoginDeletions(JdbcClient jdbc, AuditLog audit, Clock clock) { this.jdbc = jdbc; this.audit = audit; this.clock = clock; }

    /** The phone and user come from the verified patient token. Asking again while one is open returns that one. */
    @Transactional
    public Asked ask(PatientUser u, Ask in) {
        var open = jdbc.sql("SELECT requested_at FROM patient_login_deletion WHERE user_id = ? AND done_at IS NULL").param(u.userId())
            .query((rs, n) -> rs.getTimestamp(1).toInstant()).optional();
        if (open.isPresent()) return new Asked(open.get());
        Instant now = clock.instant();
        jdbc.sql("INSERT INTO patient_login_deletion (id, user_id, phone, reason, requested_at) VALUES (?, ?, ?, ?, ?)")
            .params(Ids.newId(), u.userId(), u.phone(), in == null || in.reason() == null || in.reason().isBlank() ? null : in.reason().strip(), Timestamp.from(now)).update();
        return new Asked(now);
    }

    @Transactional(readOnly = true)
    public List<Row> list(CurrentUser user) {
        Access.requirePlatform(user, Permission.OPS_MANAGE);
        return jdbc.sql("SELECT id, phone, reason, requested_at, done_at, done_name, note FROM patient_login_deletion ORDER BY done_at NULLS FIRST, requested_at LIMIT 200")
            .query((rs, n) -> new Row(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getTimestamp(4).toInstant(),
                rs.getTimestamp(5) == null ? null : rs.getTimestamp(5).toInstant(), rs.getString(6), rs.getString(7))).list();
    }

    /** After the Keycloak user of the number has been deleted (handbook 9bg). */
    @Transactional
    public Row done(CurrentUser user, UUID id, Done in) {
        Access.requirePlatform(user, Permission.OPS_MANAGE);
        int n = jdbc.sql("UPDATE patient_login_deletion SET done_at = ?, done_by = ?, done_name = ?, note = ? WHERE id = ? AND done_at IS NULL")
            .params(Timestamp.from(clock.instant()), user.userId(), StaffNames.of(user), in == null ? null : in.note(), id).update();
        if (n == 0) throw new UserError("deletion-done", "This request is already done, or was not found.");
        audit.record("patient_login.deleted", "patient_login_deletion", id, null, Map.of());
        return list(user).stream().filter(r -> r.id().equals(id)).findFirst().orElseThrow();
    }
}
