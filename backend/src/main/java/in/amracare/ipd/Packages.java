package in.amracare.ipd;

import in.amracare.audit.AuditLog;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.identity.StaffNames;
import in.amracare.ipd.PackageDtos.*;
import in.amracare.shared.Ids;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.*;

/**
 * DEV-058 in-patient packages and overruns (handbook 9ar, EC-41). Packages are set up per branch (SETTINGS_MANAGE).
 * The desk (PATIENT_REGISTER or BILL_CREATE) puts one on a stay; its terms are copied then. {@link #onStay} gives the
 * running bill what the package covers and what is outside it ({@link PackageSplit}); the owner (PACKAGE_ABSORB)
 * absorbs a line outside it, with a reason.
 */
@Service
public class Packages {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final Clock clock;

    Packages(JdbcClient jdbc, AuditLog audit, Clock clock) { this.jdbc = jdbc; this.audit = audit; this.clock = clock; }

    // ---------------------------------------------------------------- set-up

    @Transactional(readOnly = true)
    public List<PackageDtos.Package> list(CurrentUser user, UUID branch) {
        if (!Access.can(user, Permission.SETTINGS_MANAGE, branch) && !Access.can(user, Permission.PATIENT_REGISTER, branch)
            && !Access.can(user, Permission.PACKAGE_ABSORB, branch)) Access.require(user, Permission.BILL_CREATE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return jdbc.sql("SELECT * FROM ipd_package WHERE facility_id = ? ORDER BY active DESC, lower(name)").param(branch).query((rs, n) -> pkg(rs)).list();
    }

    @Transactional
    public PackageDtos.Package save(CurrentUser user, UUID branch, Input in) {
        Access.require(user, Permission.SETTINGS_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        for (UUID c : in.bedClassIds())
            if (jdbc.sql("SELECT count(*) FROM bed_class WHERE id = ?").param(c).query(Long.class).single() == 0)
                throw new UserError("bed-class-not-found", "That bed class was not found.");
        Set<UUID> seen = new HashSet<>();
        for (Item i : in.items()) {
            if (!seen.add(i.itemId())) throw new UserError("package-item-twice", "Each item once, with its number of units.");
            var kind = jdbc.sql("SELECT kind FROM stock_item WHERE id = ?").param(i.itemId()).query(String.class).optional()
                .orElseThrow(() -> new UserError("stock-item-not-found", "That item was not found."));
            if ("MEDICINE".equals(kind)) throw new UserError("consumable-only", "Medicines are not package items here; they go through the pharmacy.");
        }
        String items = JSON.writeValueAsString(in.items().stream().map(i -> Map.of("itemId", i.itemId().toString(), "units", i.units())).toList());
        String classes = pgArray(in.bedClassIds());
        Timestamp now = Timestamp.from(clock.instant());
        Integer version = jdbc.sql("SELECT version FROM ipd_package WHERE facility_id = ? AND code = ? FOR UPDATE").params(branch, in.code()).query(Integer.class).optional().orElse(null);
        boolean active = in.active() == null || in.active();
        if (version == null) {
            jdbc.sql("""
                INSERT INTO ipd_package (id, tenant_id, facility_id, code, name, price_paise, tax_category, sac_code, bed_days, bed_class_ids, consumable_allowance_paise,
                                         items, active, created_at, created_by, updated_at, updated_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?::uuid[], ?, ?::jsonb, ?, ?, ?, ?, ?)""")
                .params(Ids.newId(), user.tenantId(), branch, in.code(), in.name().strip(), paise(in.price()), in.taxCategory(), in.sacCode(), in.bedDays(), classes,
                    paise(in.consumableAllowance()), items, active, now, user.userId(), now, user.userId()).update();
        } else {
            if (in.version() == null || in.version() != version.intValue()) throw new UserError("package-changed", "Someone changed this package. Look again.");
            jdbc.sql("""
                UPDATE ipd_package SET name = ?, price_paise = ?, tax_category = ?, sac_code = ?, bed_days = ?, bed_class_ids = ?::uuid[], consumable_allowance_paise = ?,
                       items = ?::jsonb, active = ?, version = version + 1, updated_at = ?, updated_by = ? WHERE facility_id = ? AND code = ?""")
                .params(in.name().strip(), paise(in.price()), in.taxCategory(), in.sacCode(), in.bedDays(), classes, paise(in.consumableAllowance()), items, active,
                    now, user.userId(), branch, in.code()).update();
        }
        audit.record("ipd.package_saved", "facility", branch, branch, Map.of("code", in.code(), "price", in.price(), "bedDays", in.bedDays(), "active", active));
        return jdbc.sql("SELECT * FROM ipd_package WHERE facility_id = ? AND code = ?").params(branch, in.code()).query((rs, n) -> pkg(rs)).single();
    }

    // ---------------------------------------------------------------- on a stay

    @Transactional
    public void apply(CurrentUser user, UUID branch, UUID admissionId, Apply in) {
        requireDesk(user, branch);
        TenantScope.apply(jdbc, user.tenantId());
        lockOpen(branch, admissionId);
        var p = jdbc.sql("SELECT * FROM ipd_package WHERE id = ? AND facility_id = ?").params(in.packageId(), branch).query((rs, n) -> pkg(rs)).optional()
            .orElseThrow(() -> new UserError("package-not-found", "That package was not found."));
        if (!p.active()) throw new UserError("package-inactive", p.name() + " is switched off.");
        Timestamp now = Timestamp.from(clock.instant());
        jdbc.sql("UPDATE admission_package SET ended_at = ?, ended_by = ? WHERE admission_id = ? AND ended_at IS NULL").params(now, user.userId(), admissionId).update();
        jdbc.sql("""
            INSERT INTO admission_package (id, tenant_id, admission_id, package_id, code, name, price_paise, tax_category, sac_code, bed_days, bed_class_ids,
                                           consumable_allowance_paise, items, applied_at, applied_by, applied_name)
            SELECT ?, tenant_id, ?, id, code, name, price_paise, tax_category, sac_code, bed_days, bed_class_ids, consumable_allowance_paise, items, ?, ?, ?
              FROM ipd_package WHERE id = ?""")
            .params(Ids.newId(), admissionId, now, user.userId(), StaffNames.of(user), p.id()).update();
        audit.record("ipd.package_applied", "admission", admissionId, branch, Map.of("package", p.code(), "price", p.price()));
    }

    @Transactional
    public void remove(CurrentUser user, UUID branch, UUID admissionId) {
        requireDesk(user, branch);
        TenantScope.apply(jdbc, user.tenantId());
        lockOpen(branch, admissionId);
        int n = jdbc.sql("UPDATE admission_package SET ended_at = ?, ended_by = ? WHERE admission_id = ? AND ended_at IS NULL")
            .params(Timestamp.from(clock.instant()), user.userId(), admissionId).update();
        if (n == 0) throw new UserError("no-package", "This stay has no package.");
        audit.record("ipd.package_removed", "admission", admissionId, branch, Map.of());
    }

    /** EC-41: the owner approves that the hospital bears a line outside the package. */
    @Transactional
    public void absorb(CurrentUser user, UUID branch, UUID admissionId, UUID chargeId, Absorb in) {
        Access.require(user, Permission.PACKAGE_ABSORB, branch);
        TenantScope.apply(jdbc, user.tenantId());
        lockOpen(branch, admissionId);
        var stay = onStay(admissionId).orElseThrow(() -> new UserError("no-package", "This stay has no package."));
        var line = stay.lines().stream().filter(l -> l.chargeId().equals(chargeId)).findFirst()
            .orElseThrow(() -> new UserError("not-outside", "That charge is inside the package; there is nothing to absorb."));
        if (line.absorbed()) throw new UserError("already-absorbed", "That charge is already absorbed.");
        jdbc.sql("INSERT INTO ipd_absorption (id, tenant_id, admission_id, charge_id, reason, approved_at, approved_by, approved_name) VALUES (?, ?, ?, ?, ?, ?, ?, ?)")
            .params(Ids.newId(), user.tenantId(), admissionId, chargeId, in.reason().strip(), Timestamp.from(clock.instant()), user.userId(), StaffNames.of(user)).update();
        audit.record("ipd.package_absorbed", "admission", admissionId, branch, Map.of("charge", line.description(), "amount", line.outside(), "reason", in.reason().strip()));
    }

    /** The package on the stay and the split of its charges so far, if it has one. Needs the tenant scope. */
    Optional<Stay> onStay(UUID admissionId) {
        record Snap(UUID packageId, String code, String name, long price, int bedDays, Set<UUID> classes, long allowance, Map<UUID, Long> items, Instant at, String by) {}
        var snap = jdbc.sql("SELECT * FROM admission_package WHERE admission_id = ? AND ended_at IS NULL").param(admissionId)
            .query((rs, n) -> new Snap(rs.getObject("package_id", UUID.class), rs.getString("code"), rs.getString("name"), rs.getLong("price_paise"), rs.getInt("bed_days"),
                new HashSet<>(uuids(rs.getArray("bed_class_ids"))), rs.getLong("consumable_allowance_paise"), itemMap(rs.getString("items")),
                rs.getTimestamp("applied_at").toInstant(), rs.getString("applied_name"))).optional();
        if (snap.isEmpty()) return Optional.empty();
        Snap s = snap.get();
        Map<UUID, String> desc = new HashMap<>();
        List<PackageSplit.Line> lines = jdbc.sql("""
                SELECT c.id, c.kind, c.bed_day, c.bed_class_id, c.stock_item_id, c.qty_units, c.amount_paise, c.charged_at, c.description FROM ipd_charge c
                 WHERE c.admission_id = ? AND c.reverses IS NULL AND NOT EXISTS (SELECT 1 FROM ipd_charge r WHERE r.reverses = c.id)""").param(admissionId)
            .query((rs, n) -> {
                UUID id = rs.getObject(1, UUID.class);
                desc.put(id, rs.getString(9));
                return new PackageSplit.Line(id, ChargeDtos.ChargeKind.valueOf(rs.getString(2)), (Integer) rs.getObject(3), rs.getObject(4, UUID.class),
                    rs.getObject(5, UUID.class), rs.getLong(6), rs.getLong(7), rs.getTimestamp(8).toInstant());
            }).list();
        Map<UUID, String[]> absorbed = new HashMap<>();
        jdbc.sql("SELECT charge_id, reason, approved_name FROM ipd_absorption WHERE admission_id = ?").param(admissionId)
            .query((rs, n) -> absorbed.put(rs.getObject(1, UUID.class), new String[]{rs.getString(2), rs.getString(3)})).list();
        var r = PackageSplit.split(new PackageSplit.Terms(s.price(), s.bedDays(), s.classes(), s.allowance(), s.items()), lines, absorbed.keySet());
        List<Outside> out = r.parts().stream().filter(p -> p.outsidePaise() > 0 || p.absorbedPaise() > 0).map(p -> {
            String[] a = absorbed.get(p.line().id());
            boolean abs = p.absorbedPaise() > 0;
            return new Outside(p.line().id(), desc.get(p.line().id()), Beds.rupees(p.line().amountPaise()), Beds.rupees(abs ? p.absorbedPaise() : p.outsidePaise()),
                abs, abs ? a[0] : null, abs ? a[1] : null);
        }).toList();
        return Optional.of(new Stay(s.packageId(), s.code(), s.name(), Beds.rupees(s.price()), s.bedDays(), Beds.rupees(s.allowance()), Beds.rupees(r.coveredPaise()),
            Beds.rupees(r.outsidePaise()), Beds.rupees(r.absorbedPaise()), out, s.at(), s.by()));
    }

    // ---------------------------------------------------------------- helpers

    private static void requireDesk(CurrentUser user, UUID branch) {
        if (!Access.can(user, Permission.PATIENT_REGISTER, branch)) Access.require(user, Permission.BILL_CREATE, branch);
    }

    private void lockOpen(UUID branch, UUID admissionId) {
        String status = jdbc.sql("SELECT status FROM admission WHERE id = ? AND facility_id = ? FOR UPDATE").params(admissionId, branch).query(String.class).optional()
            .orElseThrow(() -> new UserError("admission-not-found", "That admission was not found."));
        if (!"ADMITTED".equals(status)) throw new UserError("admission-closed", "This patient has been discharged.");
    }

    private PackageDtos.Package pkg(ResultSet rs) throws SQLException {
        List<UUID> classes = uuids(rs.getArray("bed_class_ids"));
        List<String> names = classes.isEmpty() ? List.of() : jdbc.sql("SELECT name FROM bed_class WHERE id = ANY(?::uuid[]) ORDER BY name").param(pgArray(classes)).query(String.class).list();
        List<Item> items = new ArrayList<>();
        for (var e : itemMap(rs.getString("items")).entrySet())
            items.add(new Item(e.getKey(), e.getValue(), jdbc.sql("SELECT name FROM stock_item WHERE id = ?").param(e.getKey()).query(String.class).optional().orElse("")));
        items.sort(Comparator.comparing(Item::itemName));
        return new PackageDtos.Package(rs.getObject("id", UUID.class), rs.getString("code"), rs.getString("name"), Beds.rupees(rs.getLong("price_paise")),
            rs.getString("tax_category"), rs.getString("sac_code"), rs.getInt("bed_days"), classes, names, Beds.rupees(rs.getLong("consumable_allowance_paise")),
            items, rs.getBoolean("active"), rs.getInt("version"));
    }

    private static List<UUID> uuids(Array a) throws SQLException {
        if (a == null) return List.of();
        List<UUID> out = new ArrayList<>();
        for (Object o : (Object[]) a.getArray()) out.add(o instanceof UUID u ? u : UUID.fromString(o.toString()));
        return out;
    }

    private static Map<UUID, Long> itemMap(String json) {
        Map<UUID, Long> m = new LinkedHashMap<>();
        for (JsonNode n : JSON.readTree(json)) m.put(UUID.fromString(n.get("itemId").asString()), n.get("units").asLong());
        return m;
    }

    private static String pgArray(List<UUID> ids) { return "{" + String.join(",", ids.stream().map(UUID::toString).toList()) + "}"; }

    static long paise(String rupees) { return new BigDecimal(rupees).movePointRight(2).longValueExact(); }
}
