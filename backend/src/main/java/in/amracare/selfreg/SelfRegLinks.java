package in.amracare.selfreg;

import in.amracare.audit.AuditLog;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.selfreg.SelfRegDtos.*;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.*;

/** DEV-024: a branch's self-registration links, printed as QR posters (SETTINGS_MANAGE; handbook 9ai). */
@Service
public class SelfRegLinks {
    private static final SecureRandom RANDOM = new SecureRandom();
    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final Clock clock;
    private final String publicUrl;

    SelfRegLinks(JdbcClient jdbc, AuditLog audit, Clock clock, @Value("${amracare.links.public-url:http://localhost:5173}") String publicUrl) {
        this.jdbc = jdbc; this.audit = audit; this.clock = clock; this.publicUrl = publicUrl.replaceAll("/$", "");
    }

    @Transactional
    public List<SelfRegLink> list(CurrentUser user, UUID branch) {
        Access.require(user, Permission.SETTINGS_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return jdbc.sql(SELECT + " WHERE l.facility_id = ? ORDER BY l.revoked_at IS NOT NULL, l.created_at DESC").param(branch).query(this::link).list();
    }

    @Transactional
    public SelfRegLinkCreated create(CurrentUser user, UUID branch, NewSelfRegLink in) {
        Access.require(user, Permission.SETTINGS_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        byte[] raw = new byte[12];
        RANDOM.nextBytes(raw);
        String code = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO selfreg_link (id, tenant_id, facility_id, name, code_hash, created_at, created_by) VALUES (?, current_tenant(), ?, ?, ?, ?, ?)")
            .params(id, branch, in.name().strip(), SelfRegistration.sha256(code), Timestamp.from(clock.instant()), user.userId()).update();
        audit.record("selfreg.link_created", "selfreg_link", id, branch, Map.of("name", in.name().strip()));
        return new SelfRegLinkCreated(one(id), publicUrl + "/api/r/" + code);
    }

    @Transactional
    public SelfRegLink revoke(CurrentUser user, UUID branch, UUID id) {
        Access.require(user, Permission.SETTINGS_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        int n = jdbc.sql("UPDATE selfreg_link SET revoked_at = ?, revoked_by = ? WHERE id = ? AND facility_id = ? AND revoked_at IS NULL")
            .params(Timestamp.from(clock.instant()), user.userId(), id, branch).update();
        if (n == 0) throw new UserError("selfreg-link-not-found", "No such link at this branch, or it was stopped already.");
        audit.record("selfreg.link_stopped", "selfreg_link", id, branch, Map.of());
        return one(id);
    }

    private static final String SELECT = """
        SELECT l.*, (SELECT count(*) FROM selfreg_request r WHERE r.link_id = l.id AND r.status = 'DONE') AS done FROM selfreg_link l""";
    private SelfRegLink one(UUID id) { return jdbc.sql(SELECT + " WHERE l.id = ?").param(id).query(this::link).single(); }
    private SelfRegLink link(ResultSet rs, int n) throws SQLException {
        var seen = rs.getTimestamp("last_seen_at");
        var revoked = rs.getTimestamp("revoked_at");
        return new SelfRegLink(rs.getObject("id", UUID.class), rs.getObject("facility_id", UUID.class), rs.getString("name"),
            rs.getTimestamp("created_at").toInstant(), seen == null ? null : seen.toInstant(), revoked == null ? null : revoked.toInstant(), rs.getLong("done"));
    }
}
