package in.amracare.pharmacy;

import in.amracare.audit.AuditLog;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.pharmacy.ReorderDtos.*;
import in.amracare.pharmacy.StockDtos.BaseUnit;
import in.amracare.shared.IstClock;
import in.amracare.shared.Money;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * DEV-039 reorder levels, the reorder list and stock alerts (handbook 9v). Usable stock is the branch's balances outside
 * quarantine, not expired and not recalled. An item at or below its level is low and appears on the reorder list with
 * the packs needed to reach its target, grouped by the supplier of its last goods receipt so each group can be sent to
 * that supplier (the web shares it on WhatsApp). Expiry alerts list batches expiring within the hospital's alert days
 * and expired batches not yet in quarantine.
 */
@Service
public class Reordering {
    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final Clock clock;
    private final Returns returns;

    Reordering(JdbcClient jdbc, AuditLog audit, Clock clock, Returns returns) { this.jdbc = jdbc; this.audit = audit; this.clock = clock; this.returns = returns; }

    @Transactional
    public Level setLevel(CurrentUser user, UUID branch, UUID itemId, LevelInput in) {
        Access.require(user, Permission.STOCK_ADJUST, branch);
        TenantScope.apply(jdbc, user.tenantId());
        if (in.targetUnits() < in.minUnits()) throw new UserError("target-below-min", "Order up to a number at least as big as the reorder level.");
        if (in.minUnits() > 0 && in.targetUnits() == in.minUnits()) throw new UserError("target-below-min", "Order up to more than the reorder level.");
        int ok = jdbc.sql("SELECT count(*) FROM stock_pack p JOIN stock_item i ON i.id = p.item_id WHERE p.id = ? AND p.item_id = ? AND p.active AND i.active")
            .params(in.orderPackId(), itemId).query(Integer.class).single();
        if (ok == 0) throw new UserError("pack-not-found", "That pack is not one of this item's packs, or the item is switched off.");
        jdbc.sql("""
            INSERT INTO stock_reorder_level (tenant_id, facility_id, item_id, min_units, target_units, order_pack_id, updated_at, updated_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (facility_id, item_id) DO UPDATE SET min_units = EXCLUDED.min_units, target_units = EXCLUDED.target_units,
                order_pack_id = EXCLUDED.order_pack_id, updated_at = EXCLUDED.updated_at, updated_by = EXCLUDED.updated_by""")
            .params(user.tenantId(), branch, itemId, in.minUnits(), in.targetUnits(), in.orderPackId(), Timestamp.from(clock.instant()), user.userId()).update();
        audit.record("stock.reorder_level_set", "stock_item", itemId, branch, Map.of("min", in.minUnits(), "target", in.targetUnits()));
        return level(branch, itemId, true).getFirst();
    }

    @Transactional
    public List<Level> levels(CurrentUser user, UUID branch) {
        requireRead(user, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return level(branch, null, false);
    }

    private List<Level> level(UUID branch, UUID itemId, boolean evenOff) {
        return jdbc.sql("""
                SELECT r.*, i.name, i.base_unit, p.name AS pack, p.units FROM stock_reorder_level r JOIN stock_item i ON i.id = r.item_id
                  JOIN stock_pack p ON p.id = r.order_pack_id WHERE r.facility_id = ? AND (?::uuid IS NULL OR r.item_id = ?) AND (? OR r.min_units > 0)
                 ORDER BY lower(i.name)""").params(branch, itemId, itemId, evenOff)
            .query((rs, n) -> new Level(rs.getObject("item_id", UUID.class), rs.getString("name"), BaseUnit.valueOf(rs.getString("base_unit")), rs.getLong("min_units"),
                rs.getLong("target_units"), rs.getObject("order_pack_id", UUID.class), rs.getString("pack"), rs.getInt("units"))).list();
    }

    /** Usable units of each item at the branch (outside quarantine, not expired, not recalled). */
    private static final String ON_HAND = """
            SELECT b.item_id, sum(b.qty_units) AS on_hand FROM stock_balance b JOIN stock_location l ON l.id = b.location_id
              JOIN stock_batch sb ON sb.id = b.batch_id
             WHERE l.facility_id = :branch AND l.kind <> 'QUARANTINE' AND sb.expiry_date >= :today
               AND NOT EXISTS (SELECT 1 FROM stock_batch_recall r WHERE r.batch_id = b.batch_id) GROUP BY b.item_id""";

    @Transactional
    public List<ReorderGroup> reorderList(CurrentUser user, UUID branch) {
        requireRead(user, branch);
        TenantScope.apply(jdbc, user.tenantId());
        LocalDate today = new IstClock(clock).today();
        Timestamp since = Timestamp.from(clock.instant().minus(30, ChronoUnit.DAYS));
        record Row(ReorderLine line, UUID supplierId, String supplierName, String supplierPhone) {}
        var rows = jdbc.sql("""
                WITH oh AS (""" + ON_HAND + """
                ), last_grn AS (
                  SELECT DISTINCT ON (gl.item_id) gl.item_id, g.supplier_id, gl.rate_paise, gl.pack_id
                    FROM grn_line gl JOIN grn g ON g.id = gl.grn_id WHERE g.facility_id = :branch ORDER BY gl.item_id, g.received_at DESC
                ), used AS (
                  SELECT m.item_id, -sum(m.qty_units) AS used FROM stock_movement m
                   WHERE m.facility_id = :branch AND m.kind IN ('ISSUE', 'DISPENSE') AND m.at >= :since GROUP BY m.item_id
                )
                SELECT r.item_id, i.name, i.base_unit, coalesce(oh.on_hand, 0) AS on_hand, r.min_units, r.target_units, r.order_pack_id, p.name AS pack, p.units,
                       coalesce(used.used, 0) AS used, lg.supplier_id, s.name AS supplier, s.phone,
                       CASE WHEN lg.pack_id = r.order_pack_id THEN lg.rate_paise END AS rate
                  FROM stock_reorder_level r JOIN stock_item i ON i.id = r.item_id AND i.active JOIN stock_pack p ON p.id = r.order_pack_id
                  LEFT JOIN oh ON oh.item_id = r.item_id LEFT JOIN used ON used.item_id = r.item_id
                  LEFT JOIN last_grn lg ON lg.item_id = r.item_id LEFT JOIN supplier s ON s.id = lg.supplier_id AND s.active
                 WHERE r.facility_id = :branch AND r.min_units > 0 AND coalesce(oh.on_hand, 0) <= r.min_units
                 ORDER BY s.name NULLS LAST, lower(i.name)""")
            .param("branch", branch).param("today", today).param("since", since)
            .query((rs, n) -> {
                long onHand = rs.getLong("on_hand"), target = rs.getLong("target_units");
                int units = rs.getInt("units");
                int packs = (int) Math.max(1, (target - onHand + units - 1) / units);
                long rate = rs.getLong("rate");
                String lastRate = rs.wasNull() ? null : StockItems.rupees(new Money(rate));
                String supplier = rs.getString("supplier");
                return new Row(new ReorderLine(rs.getObject("item_id", UUID.class), rs.getString("name"), BaseUnit.valueOf(rs.getString("base_unit")), onHand,
                    rs.getLong("min_units"), target, rs.getObject("order_pack_id", UUID.class), rs.getString("pack"), units, packs, rs.getLong("used"), lastRate),
                    supplier == null ? null : rs.getObject("supplier_id", UUID.class), supplier, supplier == null ? null : rs.getString("phone"));
            }).list();
        Map<Optional<UUID>, ReorderGroup> groups = new LinkedHashMap<>();
        for (Row r : rows) {
            var key = Optional.ofNullable(r.supplierId());
            var g = groups.computeIfAbsent(key, k -> new ReorderGroup(r.supplierId(), r.supplierName(), r.supplierPhone(), new ArrayList<>()));
            g.lines().add(r.line());
        }
        return List.copyOf(groups.values());
    }

    @Transactional
    public Alerts alerts(CurrentUser user, UUID branch) {
        requireRead(user, branch);
        TenantScope.apply(jdbc, user.tenantId());
        LocalDate today = new IstClock(clock).today();
        int days = returns.expiryAlertDays(user.tenantId());
        TenantScope.apply(jdbc, user.tenantId());
        var low = jdbc.sql("WITH oh AS (" + ON_HAND + """
                ) SELECT r.item_id, i.name, i.base_unit, coalesce(oh.on_hand, 0) AS on_hand, r.min_units FROM stock_reorder_level r
                    JOIN stock_item i ON i.id = r.item_id AND i.active LEFT JOIN oh ON oh.item_id = r.item_id
                   WHERE r.facility_id = :branch AND r.min_units > 0 AND coalesce(oh.on_hand, 0) <= r.min_units ORDER BY coalesce(oh.on_hand, 0)::numeric / r.min_units, lower(i.name)""")
            .param("branch", branch).param("today", today)
            .query((rs, n) -> new LowStock(rs.getObject(1, UUID.class), rs.getString(2), BaseUnit.valueOf(rs.getString(3)), rs.getLong(4), rs.getLong(5))).list();
        var batches = jdbc.sql("""
                SELECT b.item_id, i.name, b.batch_id, sb.batch_no, sb.expiry_date, b.location_id, l.name AS loc, b.qty_units, i.base_unit
                  FROM stock_balance b JOIN stock_location l ON l.id = b.location_id JOIN stock_batch sb ON sb.id = b.batch_id JOIN stock_item i ON i.id = b.item_id
                 WHERE l.facility_id = ? AND l.kind <> 'QUARANTINE' AND b.qty_units > 0 AND sb.expiry_date <= ?
                 ORDER BY sb.expiry_date, lower(i.name), l.name LIMIT 500""")
            .params(branch, today.plusDays(days))
            .query((rs, n) -> {
                LocalDate exp = rs.getObject("expiry_date", LocalDate.class);
                return new ExpiryAlert(rs.getObject("item_id", UUID.class), rs.getString("name"), rs.getObject("batch_id", UUID.class), rs.getString("batch_no"), exp,
                    ChronoUnit.DAYS.between(today, exp), rs.getObject("location_id", UUID.class), rs.getString("loc"), rs.getLong("qty_units"),
                    BaseUnit.valueOf(rs.getString("base_unit")));
            }).list();
        return new Alerts(days, low, batches.stream().filter(b -> b.daysLeft() >= 0).toList(), batches.stream().filter(b -> b.daysLeft() < 0).toList());
    }

    private static void requireRead(CurrentUser user, UUID branch) {
        for (Permission p : List.of(Permission.STOCK_READ, Permission.DISPENSE, Permission.STOCK_ADJUST)) if (Access.can(user, p, branch)) return;
        Access.require(user, Permission.DRUG_MANAGE, branch);
    }
}
