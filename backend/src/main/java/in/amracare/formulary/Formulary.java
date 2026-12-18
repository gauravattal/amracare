package in.amracare.formulary;

import in.amracare.audit.AuditLog;
import in.amracare.formulary.DrugDtos.*;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.shared.Ids;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.*;

/**
 * DEV-031 the hospital's medicine list (handbook 9n). Prescribers, pharmacy and admins read it (PRESCRIPTION_WRITE,
 * DRUG_MANAGE, DISPENSE or STOCK_READ); DRUG_MANAGE (admin, owner, pharmacist) adds and changes drugs and switches them
 * off. A drug is never deleted, because old prescriptions point at it. A starter list of common OPD medicines
 * ({@code formulary/starter-drugs.json}) can be added in one go; its dose limits are AmraCare's defaults and must be
 * reviewed by each hospital's doctors and pharmacist.
 */
@Service
public class Formulary {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final Clock clock;

    Formulary(JdbcClient jdbc, AuditLog audit, Clock clock) { this.jdbc = jdbc; this.audit = audit; this.clock = clock; }

    @Transactional
    public List<Drug> search(CurrentUser user, UUID branch, String q, boolean includeInactive, int limit) {
        requireRead(user, branch);
        TenantScope.apply(jdbc, user.tenantId());
        String like = "%" + (q == null ? "" : q.strip().toLowerCase(Locale.ROOT).replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")) + "%";
        return jdbc.sql("""
                SELECT * FROM drug d WHERE (? OR d.active)
                  AND (lower(d.generic_name) LIKE ? OR lower(coalesce(d.brand_name, '')) LIKE ? OR array_to_string(d.ingredients, ' ') LIKE ?)
                ORDER BY lower(d.generic_name) LIKE ? DESC, lower(d.generic_name), d.form, d.strength LIMIT ?""")
            .params(includeInactive, like, like, like, like.substring(1), Math.max(1, Math.min(limit, 200)))
            .query((rs, n) -> drug(rs)).list();
    }

    @Transactional
    public Drug get(CurrentUser user, UUID branch, UUID id) {
        requireRead(user, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return find(id).orElseThrow(() -> new UserError("drug-not-found", "That medicine is not in the list."));
    }

    @Transactional
    public Drug create(CurrentUser user, UUID branch, DrugInput in) {
        Access.require(user, Permission.DRUG_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        Clean c = clean(in);
        UUID id = Ids.newId();
        insert(user.tenantId(), id, c, user.userId());
        audit.record("drug.added", "drug", id, branch, Map.of("name", c.generic(), "strength", c.strength()));
        return find(id).orElseThrow();
    }

    @Transactional
    public Drug update(CurrentUser user, UUID branch, UUID id, DrugInput in) {
        Access.require(user, Permission.DRUG_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        Drug before = find(id).orElseThrow(() -> new UserError("drug-not-found", "That medicine is not in the list."));
        if (in.version() == null || !in.version().equals(before.version()))
            throw new UserError("drug-changed", "Someone else changed this medicine just now. Look at it again and retry.");
        Clean c = clean(in);
        try {
            jdbc.sql("""
                UPDATE drug SET generic_name = ?, brand_name = ?, form = ?, strength = ?, dose_unit = ?, mg_per_unit = ?, ingredients = ?,
                       classes = ?, child_mg_per_kg_day_min = ?, child_mg_per_kg_day_max = ?, adult_max_mg_day = ?, default_route = ?,
                       active = ?, version = version + 1, updated_at = ?, updated_by = ?
                 WHERE id = ? AND version = ?""")
                .params(c.generic(), c.brand(), c.form().name(), c.strength(), c.unit().name(), c.mgPerUnit(), c.ingredients(), c.classes(),
                    c.childMin(), c.childMax(), c.adultMax(), c.route().name(), in.active() == null ? before.active() : in.active(),
                    Timestamp.from(clock.instant()), user.userId(), id, before.version())
                .update();
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw new UserError("drug-exists", "This medicine (name, brand, strength and form) is already in the list.");
        }
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("name", c.generic());
        if (in.active() != null && !in.active().equals(before.active())) details.put("active", in.active());
        audit.record("drug.changed", "drug", id, branch, details);
        return find(id).orElseThrow();
    }

    /** Adds the starter list's medicines that are not in the list yet (same name, brand, strength and form). */
    @Transactional
    public StarterResult addStarterList(CurrentUser user, UUID branch) {
        Access.require(user, Permission.DRUG_MANAGE, branch);
        StarterResult r = importStarter(user.tenantId(), user.userId());
        audit.record("drug.starter_added", "drug", null, branch, Map.of("added", r.added()));
        return r;
    }

    /** For the demo seed and hospital onboarding: no permission check. */
    @Transactional
    public StarterResult importStarter(UUID tenantId, String by) {
        TenantScope.apply(jdbc, tenantId);
        int added = 0, there = 0;
        for (JsonNode n : starter()) {
            Clean c = clean(new DrugInput(n.get("generic").asString(), n.hasNonNull("brand") ? n.get("brand").asString() : null,
                DrugForm.valueOf(n.get("form").asString()), n.get("strength").asString(), DoseUnit.valueOf(n.get("unit").asString()),
                dec(n, "mgPerUnit"), strings(n.get("ingredients")), strings(n.get("classes")), dec(n, "childMin"), dec(n, "childMax"),
                dec(n, "adultMax"), Route.valueOf(n.get("route").asString()), null, null));
            boolean exists = jdbc.sql("""
                    SELECT count(*) FROM drug WHERE lower(generic_name) = lower(?) AND lower(coalesce(brand_name, '')) = lower(coalesce(?, ''))
                       AND lower(strength) = lower(?) AND form = ?""")
                .params(c.generic(), c.brand(), c.strength(), c.form().name()).query(Integer.class).single() > 0;
            if (exists) { there++; continue; }
            insert(tenantId, Ids.newId(), c, by);
            added++;
        }
        return new StarterResult(added, there);
    }

    /** For prescriptions: the drugs by id, any state (the caller decides about switched-off ones). No permission check. */
    @Transactional
    public Map<UUID, DrugFacts> facts(UUID tenantId, Collection<UUID> ids) {
        if (ids.isEmpty()) return Map.of();
        TenantScope.apply(jdbc, tenantId);
        Map<UUID, DrugFacts> out = new HashMap<>();
        for (UUID id : new LinkedHashSet<>(ids)) find(id).ifPresent(d -> out.put(id, facts(d)));
        return out;
    }

    /** DEV-034: every medicine switched on, for making stock items. No permission check. */
    @Transactional
    public List<DrugFacts> allActive(UUID tenantId) {
        TenantScope.apply(jdbc, tenantId);
        return jdbc.sql("SELECT * FROM drug d WHERE d.active ORDER BY lower(d.generic_name), d.form, d.strength")
            .query((rs, n) -> facts(drug(rs))).list();
    }

    // ---------------------------------------------------------------- helpers

    private record Clean(String generic, String brand, DrugForm form, String strength, DoseUnit unit, BigDecimal mgPerUnit,
                         String[] ingredients, String[] classes, BigDecimal childMin, BigDecimal childMax, BigDecimal adultMax, Route route) {}

    private static Clean clean(DrugInput in) {
        String generic = in.genericName().strip().replaceAll("\\s+", " ");
        String brand = in.brandName() == null || in.brandName().isBlank() ? null : in.brandName().strip().replaceAll("\\s+", " ");
        if ((in.childMgPerKgDayMin() == null) != (in.childMgPerKgDayMax() == null))
            throw new UserError("child-range-incomplete", "Give both the lowest and highest child dose per kg, or neither.");
        if (in.childMgPerKgDayMin() != null && in.childMgPerKgDayMin().compareTo(in.childMgPerKgDayMax()) > 0)
            throw new UserError("child-range-order", "The lowest child dose must not be above the highest.");
        List<String> ingredients = lower(in.ingredients());
        if (ingredients.isEmpty()) ingredients = List.of(generic.toLowerCase(Locale.ROOT));
        return new Clean(generic, brand, in.form(), in.strength().strip(), in.doseUnit(), in.mgPerUnit(), ingredients.toArray(String[]::new),
            lower(in.classes()).toArray(String[]::new), in.childMgPerKgDayMin(), in.childMgPerKgDayMax(), in.adultMaxMgDay(),
            in.defaultRoute() == null ? Route.ORAL : in.defaultRoute());
    }

    private void insert(UUID tenantId, UUID id, Clean c, String by) {
        try {
            jdbc.sql("""
                INSERT INTO drug (id, tenant_id, generic_name, brand_name, form, strength, dose_unit, mg_per_unit, ingredients, classes,
                                  child_mg_per_kg_day_min, child_mg_per_kg_day_max, adult_max_mg_day, default_route, created_at, created_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(id, tenantId, c.generic(), c.brand(), c.form().name(), c.strength(), c.unit().name(), c.mgPerUnit(), c.ingredients(),
                    c.classes(), c.childMin(), c.childMax(), c.adultMax(), c.route().name(), Timestamp.from(clock.instant()), by)
                .update();
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw new UserError("drug-exists", "This medicine (name, brand, strength and form) is already in the list.");
        }
    }

    private Optional<Drug> find(UUID id) {
        return jdbc.sql("SELECT * FROM drug d WHERE d.id = ?").param(id).query((rs, n) -> drug(rs)).optional();
    }

    private static Drug drug(ResultSet rs) throws SQLException {
        String generic = rs.getString("generic_name"), brand = rs.getString("brand_name"), strength = rs.getString("strength");
        DrugForm form = DrugForm.valueOf(rs.getString("form"));
        return new Drug(rs.getObject("id", UUID.class), generic, brand, form, strength, DoseUnit.valueOf(rs.getString("dose_unit")),
            rs.getBigDecimal("mg_per_unit"), array(rs, "ingredients"), array(rs, "classes"), rs.getBigDecimal("child_mg_per_kg_day_min"),
            rs.getBigDecimal("child_mg_per_kg_day_max"), rs.getBigDecimal("adult_max_mg_day"), Route.valueOf(rs.getString("default_route")),
            rs.getBoolean("active"), rs.getInt("version"), label(generic, brand, strength, form));
    }

    public static String label(String generic, String brand, String strength, DrugForm form) {
        return generic + (brand == null ? "" : " (" + brand + ")") + " " + strength + " " + form.name().toLowerCase(Locale.ROOT);
    }

    private static DrugFacts facts(Drug d) {
        return new DrugFacts(d.id(), d.label(), d.genericName(), d.brandName(), d.form(), d.strength(), d.doseUnit(), d.mgPerUnit(),
            d.ingredients(), d.classes(), d.childMgPerKgDayMin(), d.childMgPerKgDayMax(), d.adultMaxMgDay(), d.defaultRoute(), d.active());
    }

    private static List<String> array(ResultSet rs, String col) throws SQLException {
        java.sql.Array a = rs.getArray(col);
        return a == null ? List.of() : List.of((String[]) a.getArray());
    }

    private static List<String> lower(List<String> in) {
        if (in == null) return List.of();
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (String s : in) if (s != null && !s.isBlank()) out.add(s.strip().toLowerCase(Locale.ROOT).replaceAll("\\s+", " "));
        return List.copyOf(out);
    }

    private static List<JsonNode> starter() {
        try (InputStream in = new ClassPathResource("formulary/starter-drugs.json").getInputStream()) {
            List<JsonNode> out = new ArrayList<>();
            JSON.readTree(in).forEach(out::add);
            return out;
        } catch (IOException e) {
            throw new IllegalStateException("starter-drugs.json missing", e);
        }
    }

    private static BigDecimal dec(JsonNode n, String f) { return n.hasNonNull(f) ? n.get(f).decimalValue() : null; }

    private static List<String> strings(JsonNode n) {
        List<String> out = new ArrayList<>();
        if (n != null) n.forEach(x -> out.add(x.asString()));
        return out;
    }

    private static void requireRead(CurrentUser user, UUID branch) {
        for (Permission p : List.of(Permission.PRESCRIPTION_WRITE, Permission.DRUG_MANAGE, Permission.DISPENSE))
            if (Access.can(user, p, branch)) return;
        Access.require(user, Permission.STOCK_READ, branch);
    }
}
