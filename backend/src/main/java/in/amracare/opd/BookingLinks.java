package in.amracare.opd;

import in.amracare.audit.AuditLog;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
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
import java.util.Optional;
import java.util.UUID;

/**
 * DEV-047 (handbook 9ad): a branch's public booking link (SETTINGS_MANAGE). The code is 12 random bytes (16
 * characters); only its SHA-256 is kept, so the link is shown once. Stopping a link closes its page at once.
 */
@Service
public class BookingLinks {
    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final TokenLinks links;
    private final Clock clock;

    BookingLinks(JdbcClient jdbc, AuditLog audit, TokenLinks links, Clock clock) { this.jdbc = jdbc; this.audit = audit; this.links = links; this.clock = clock; }

    public record NewBookingLink(@NotBlank @Size(max = 80) String name) {}
    public record BookingLink(@NotNull UUID id, @NotNull UUID facilityId, @NotNull String name, @NotNull Instant createdAt,
                              Instant revokedAt, Instant lastSeenAt) {}
    public record BookingLinkCreated(@NotNull BookingLink link,
                                     @Schema(description = "The full link; shown only now") @NotNull String url) {}

    @Transactional
    public List<BookingLink> list(CurrentUser user, UUID branch) {
        Access.require(user, Permission.SETTINGS_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return jdbc.sql("SELECT * FROM booking_link WHERE facility_id = ? ORDER BY revoked_at NULLS FIRST, created_at DESC").param(branch)
            .query((rs, n) -> row(rs)).list();
    }

    @Transactional
    public BookingLinkCreated create(CurrentUser user, UUID branch, NewBookingLink in) {
        Access.require(user, Permission.SETTINGS_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        String code = TokenLinks.newCode(12);
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO booking_link (id, tenant_id, facility_id, name, code_hash, created_at, created_by) VALUES (?, ?, ?, ?, ?, ?, ?)")
            .params(id, user.tenantId(), branch, in.name().strip(), TokenLinks.sha256(code), Timestamp.from(clock.instant()), user.userId()).update();
        audit.record("booking_link.created", "booking_link", id, branch, Map.of("name", in.name().strip()));
        return new BookingLinkCreated(get(id), links.base() + "/api/book/" + code);
    }

    @Transactional
    public BookingLink revoke(CurrentUser user, UUID branch, UUID id) {
        Access.require(user, Permission.SETTINGS_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        int n = jdbc.sql("UPDATE booking_link SET revoked_at = ?, revoked_by = ? WHERE id = ? AND facility_id = ? AND revoked_at IS NULL")
            .params(Timestamp.from(clock.instant()), user.userId(), id, branch).update();
        if (n == 0) throw new UserError("link-not-found", "No such link at this branch, or it was stopped already.");
        audit.record("booking_link.revoked", "booking_link", id, branch, Map.of());
        return get(id);
    }

    private BookingLink get(UUID id) { return jdbc.sql("SELECT * FROM booking_link WHERE id = ?").param(id).query((rs, n) -> row(rs)).single(); }

    private static BookingLink row(java.sql.ResultSet rs) throws java.sql.SQLException {
        var r = rs.getTimestamp("revoked_at"); var l = rs.getTimestamp("last_seen_at");
        return new BookingLink(rs.getObject("id", UUID.class), rs.getObject("facility_id", UUID.class), rs.getString("name"),
            rs.getTimestamp("created_at").toInstant(), r == null ? null : r.toInstant(), l == null ? null : l.toInstant());
    }

    record Found(UUID linkId, UUID tenantId, UUID facilityId) {}

    /** The live link for a code (16 characters), then the hospital's scope is applied. */
    Optional<Found> open(String code) {
        if (code == null || !code.matches("[A-Za-z0-9_-]{16}")) return Optional.empty();
        jdbc.sql("SELECT set_config('app.link_code', ?, true)").param(TokenLinks.sha256(code)).query(String.class).single();
        var f = jdbc.sql("SELECT id, tenant_id, facility_id FROM booking_link WHERE code_hash = current_setting('app.link_code') AND revoked_at IS NULL")
            .query((rs, n) -> new Found(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class))).optional();
        jdbc.sql("SELECT set_config('app.link_code', '', true)").query(String.class).single();
        f.ifPresent(x -> {
            TenantScope.apply(jdbc, x.tenantId());
            jdbc.sql("UPDATE booking_link SET last_seen_at = ? WHERE id = ? AND (last_seen_at IS NULL OR last_seen_at < ?)")
                .params(Timestamp.from(clock.instant()), x.linkId(), Timestamp.from(clock.instant().minusSeconds(60))).update();
        });
        return f;
    }
}
