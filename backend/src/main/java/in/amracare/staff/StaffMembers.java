package in.amracare.staff;

import in.amracare.tenancy.TenantScope;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.*;

/**
 * The hospital's staff logins as the app keeps them (staff_member), always in step with Keycloak (StaffDirectory).
 * DEV-020 uses it to make the owner at signup and to give owners each new branch; DEV-021 adds invitations, changes
 * and disabling (handbook 9ag, 9ah). The database row is written first, Keycloak last, inside the caller's
 * transaction, so a refusal from Keycloak (a taken name, a weak password) leaves nothing behind.
 */
@Service
public class StaffMembers {
    private final JdbcClient jdbc;
    private final StaffDirectory directory;
    private final Clock clock;

    StaffMembers(JdbcClient jdbc, StaffDirectory directory, Clock clock) { this.jdbc = jdbc; this.directory = directory; this.clock = clock; }

    /** The hospital's first owner, with the password chosen at signup. Returns the login's id. */
    @Transactional(propagation = Propagation.MANDATORY)
    public String createOwner(UUID tenantId, String username, String fullName, String phone, UUID branch, String password) {
        TenantScope.apply(jdbc, tenantId);
        if (directory.usernameTaken(username)) throw new in.amracare.shared.UserError("login-name-taken", "This login name is already used.");
        String userId = directory.create(new StaffDirectory.Login(username, fullName, phone, tenantId, Set.of(branch), Set.of("owner")), password);
        jdbc.sql("""
                INSERT INTO staff_member (id, tenant_id, user_id, username, full_name, phone, roles, branch_ids, status, created_at, created_by, created_name, joined_at)
                VALUES (?, ?, ?, ?, ?, ?, ARRAY['owner'], CAST(? AS uuid[]), 'ACTIVE', ?, 'system:signup', 'Signup', ?)""")
            .params(UUID.randomUUID(), tenantId, userId, username, fullName, phone, "{" + branch + "}", Timestamp.from(clock.instant()),
                Timestamp.from(clock.instant())).update();
        return userId;
    }

    /**
     * A new branch: every owner works there (and the person who made it, if not an owner). Their logins get it too;
     * it shows in their branch list after they next sign in.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public int addBranch(UUID tenantId, UUID branch, String madeBy) {
        TenantScope.apply(jdbc, tenantId);
        record Row(UUID id, String userId, String username, String fullName, String phone, List<String> roles, List<UUID> branches) {}
        var rows = jdbc.sql("""
                SELECT id, user_id, username, full_name, phone, roles, branch_ids FROM staff_member
                WHERE status <> 'DISABLED' AND ('owner' = ANY(roles) OR user_id = ?) FOR UPDATE""").param(madeBy)
            .query((rs, n) -> new Row(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                Arrays.asList((String[]) rs.getArray(6).getArray()), Arrays.asList((UUID[]) rs.getArray(7).getArray()))).list();
        int changed = 0;
        for (Row r : rows) {
            if (r.branches().contains(branch)) continue;
            var branches = new LinkedHashSet<>(r.branches());
            branches.add(branch);
            jdbc.sql("UPDATE staff_member SET branch_ids = CAST(? AS uuid[]), updated_at = ?, updated_by = ?, updated_name = 'New branch', version = version + 1 WHERE id = ?")
                .params(array(branches), Timestamp.from(clock.instant()), madeBy, r.id()).update();
            directory.update(r.userId(), new StaffDirectory.Login(r.username(), r.fullName(), r.phone(), tenantId, branches, new HashSet<>(r.roles())));
            changed++;
        }
        return changed;
    }

    static String array(Collection<UUID> ids) {
        return "{" + String.join(",", ids.stream().map(UUID::toString).toList()) + "}";
    }
}
