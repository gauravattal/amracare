package in.amracare.clinical;

import in.amracare.audit.AuditLog;
import in.amracare.clinical.LabDtos.*;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.shared.Ids;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.*;

/**
 * DEV-033 the hospital's list of lab tests and investigations (handbook 9p). LAB_MANAGE (admin, owner) adds, changes
 * and switches tests off (never deleted); doctors (LAB_ORDER) and the lab desk (LAB_RESULT_UPLOAD) read it. A starter
 * list of 32 common tests ({@code lab/starter-tests.json}) can be added in one go.
 */
@Service
public class LabCatalogue {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final Clock clock;

    LabCatalogue(JdbcClient jdbc, AuditLog audit, Clock clock) { this.jdbc = jdbc; this.audit = audit; this.clock = clock; }

    @Transactional
    public List<LabTest> search(CurrentUser user, UUID branch, String q, boolean includeInactive, int limit) {
        if (!Access.can(user, Permission.LAB_ORDER, branch) && !Access.can(user, Permission.LAB_RESULT_UPLOAD, branch))
            Access.require(user, Permission.LAB_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        String like = "%" + (q == null ? "" : q.strip().toLowerCase(Locale.ROOT).replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")) + "%";
        return jdbc.sql("""
                SELECT * FROM lab_test WHERE (? OR active) AND (lower(name) LIKE ? OR lower(code) LIKE ?)
                ORDER BY lower(code) LIKE ? DESC, lower(name) LIKE ? DESC, category, name LIMIT ?""")
            .params(includeInactive, like, like, like.substring(1), like.substring(1), Math.max(1, Math.min(limit, 200)))
            .query((rs, n) -> test(rs)).list();
    }

    @Transactional
    public LabTest create(CurrentUser user, UUID branch, LabTestInput in) {
        Access.require(user, Permission.LAB_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        UUID id = Ids.newId();
        insert(user.tenantId(), id, in, user.userId());
        audit.record("lab.test_added", "lab_test", id, branch, Map.of("code", in.code().toUpperCase(Locale.ROOT)));
        return find(id).orElseThrow();
    }

    @Transactional
    public LabTest update(CurrentUser user, UUID branch, UUID id, LabTestInput in) {
        Access.require(user, Permission.LAB_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        LabTest before = find(id).orElseThrow(() -> new UserError("lab-test-not-found", "That test is not in the list."));
        if (in.version() == null || !in.version().equals(before.version()))
            throw new UserError("lab-test-changed", "Someone else changed this test just now. Look at it again and retry.");
        if (!before.code().equalsIgnoreCase(in.code())) throw new UserError("lab-code-fixed", "A test's code cannot be changed. Add a new test instead.");
        jdbc.sql("""
            UPDATE lab_test SET name = ?, category = ?, sample = ?, active = ?, version = version + 1, updated_at = ?, updated_by = ?
             WHERE id = ? AND version = ?""")
            .params(in.name().strip(), in.category().name(), blank(in.sample()), in.active() == null ? before.active() : in.active(),
                Timestamp.from(clock.instant()), user.userId(), id, before.version()).update();
        audit.record("lab.test_changed", "lab_test", id, branch, Map.of("code", before.code()));
        return find(id).orElseThrow();
    }

    @Transactional
    public LabStarterResult addStarterList(CurrentUser user, UUID branch) {
        Access.require(user, Permission.LAB_MANAGE, branch);
        var r = importStarter(user.tenantId(), user.userId());
        audit.record("lab.starter_added", "lab_test", null, branch, Map.of("added", r.added()));
        return r;
    }

    /** For the demo seed and onboarding: no permission check. */
    @Transactional
    public LabStarterResult importStarter(UUID tenantId, String by) {
        TenantScope.apply(jdbc, tenantId);
        int added = 0, there = 0;
        try (var in = new ClassPathResource("lab/starter-tests.json").getInputStream()) {
            for (JsonNode n : JSON.readTree(in)) {
                String code = n.get("code").asString();
                if (jdbc.sql("SELECT count(*) FROM lab_test WHERE code = ?").param(code).query(Integer.class).single() > 0) { there++; continue; }
                insert(tenantId, Ids.newId(), new LabTestInput(code, n.get("name").asString(), Category.valueOf(n.get("category").asString()),
                    n.hasNonNull("sample") ? n.get("sample").asString() : null, null, null), by);
                added++;
            }
        } catch (IOException e) {
            throw new IllegalStateException("starter-tests.json missing", e);
        }
        return new LabStarterResult(added, there);
    }

    /** For orders: tests by id (any state). No permission check; the caller has applied the tenant scope. */
    Map<UUID, LabTest> byIds(Collection<UUID> ids) {
        Map<UUID, LabTest> out = new HashMap<>();
        for (UUID id : new LinkedHashSet<>(ids)) find(id).ifPresent(t -> out.put(id, t));
        return out;
    }

    private void insert(UUID tenantId, UUID id, LabTestInput in, String by) {
        try {
            jdbc.sql("INSERT INTO lab_test (id, tenant_id, code, name, category, sample, created_at, created_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?)")
                .params(id, tenantId, in.code().strip().toUpperCase(Locale.ROOT), in.name().strip(), in.category().name(), blank(in.sample()),
                    Timestamp.from(clock.instant()), by).update();
        } catch (DuplicateKeyException e) {
            throw new UserError("lab-test-exists", "A test with this code is already in the list.");
        }
    }

    private Optional<LabTest> find(UUID id) {
        return jdbc.sql("SELECT * FROM lab_test WHERE id = ?").param(id).query((rs, n) -> test(rs)).optional();
    }

    private static LabTest test(ResultSet rs) throws SQLException {
        return new LabTest(rs.getObject("id", UUID.class), rs.getString("code"), rs.getString("name"), Category.valueOf(rs.getString("category")),
            rs.getString("sample"), rs.getBoolean("active"), rs.getInt("version"));
    }

    private static String blank(String s) { return s == null || s.isBlank() ? null : s.strip(); }
}
