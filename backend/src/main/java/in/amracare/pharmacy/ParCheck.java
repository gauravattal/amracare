package in.amracare.pharmacy;

import in.amracare.audit.AuditLog;
import in.amracare.numbering.NumberSeries;
import in.amracare.shared.Ids;
import in.amracare.shared.IstClock;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;

/**
 * DEV-055 (handbook 9ao): the par level check. The ledger calls {@link #check} in the same transaction whenever stock
 * leaves a ward store; when the usable stock of the item there falls below its minimum, the item goes on the store's
 * open indent for enough to bring it back to par. One open indent per ward store and supplying store, one line per
 * item, both kept by unique indexes when two movements race.
 */
@Component
class ParCheck {
    static final String SERIES = "indent";
    private final JdbcClient jdbc;
    private final NumberSeries numbers;
    private final AuditLog audit;
    private final Clock clock;

    ParCheck(JdbcClient jdbc, NumberSeries numbers, AuditLog audit, Clock clock) { this.jdbc = jdbc; this.numbers = numbers; this.audit = audit; this.clock = clock; }

    record Par(UUID supplyId, long min, long par) {}

    /** Puts the item on the ward store's open indent when its usable stock is below the minimum. Returns the indent, or null. */
    UUID check(UUID tenant, StockLedger.Loc loc, UUID itemId, String by, String byName) {
        Par p = jdbc.sql("SELECT supply_location_id, min_units, par_units FROM substore_par WHERE location_id = ? AND item_id = ? AND active")
            .params(loc.id(), itemId).query((rs, n) -> new Par(rs.getObject(1, UUID.class), rs.getLong(2), rs.getLong(3))).optional().orElse(null);
        if (p == null) return null;
        long usable = usable(loc.id(), itemId);
        if (usable >= p.min()) return null;
        long need = wholePacks(itemId, p.par() - usable);
        UUID indent = openIndent(tenant, loc, p.supplyId(), true, by, byName, false);
        if (indent == null) return null;   // its indent is being issued right now; issuing checks this store again at its end
        Timestamp now = Timestamp.from(clock.instant());
        int added = jdbc.sql("""
                INSERT INTO ward_indent_line (id, tenant_id, indent_id, item_id, requested_units, auto, added_at, added_by) VALUES (?, ?, ?, ?, ?, true, ?, ?)
                ON CONFLICT (indent_id, item_id) DO UPDATE SET requested_units = greatest(ward_indent_line.requested_units, EXCLUDED.requested_units)
                 WHERE ward_indent_line.requested_units < EXCLUDED.requested_units""")
            .params(Ids.newId(), tenant, indent, itemId, need, now, by).update();
        if (added > 0)
            audit.recordSystem(tenant, "par-levels", "stock.indent_line_auto", "ward_indent", indent, Map.of("location", loc.name(), "item", itemId.toString(),
                "usable", usable, "min", p.min(), "par", p.par(), "requested", need));
        return indent;
    }

    /** Usable stock: unexpired, not recalled. */
    long usable(UUID locationId, UUID itemId) {
        return jdbc.sql("""
                SELECT coalesce(sum(sb.qty_units), 0) FROM stock_balance sb JOIN stock_batch b ON b.id = sb.batch_id
                 WHERE sb.location_id = ? AND sb.item_id = ? AND b.expiry_date >= ? AND NOT EXISTS (SELECT 1 FROM stock_batch_recall r WHERE r.batch_id = b.id)""")
            .params(locationId, itemId, new IstClock(clock).today()).query(Long.class).single();
    }

    /** Rounds up to whole smallest packs when the item is not split below its pack. */
    long wholePacks(UUID itemId, long units) {
        var r = jdbc.sql("SELECT i.allow_loose, (SELECT min(units) FROM stock_pack p WHERE p.item_id = i.id AND p.active) FROM stock_item i WHERE i.id = ?").param(itemId)
            .query((rs, n) -> new long[]{rs.getBoolean(1) ? 1 : 0, rs.getLong(2)}).single();
        long pack = r[0] == 1 || r[1] <= 0 ? 1 : r[1];
        return (units + pack - 1) / pack * pack;
    }

    /**
     * The open indent from this ward store to this supplying store, made if there is none (numbered IND/…). Without
     * {@code wait}, an indent being issued or cancelled right now is skipped and null returned: the movement that
     * called holds stock rows the issue needs, so waiting could deadlock. Adding lines takes a shared lock, so movements
     * at the same store never wait for each other here; issuing and cancelling take the row exclusively.
     */
    UUID openIndent(UUID tenant, StockLedger.Loc loc, UUID supplyId, boolean auto, String by, String byName, boolean wait) {
        if (jdbc.sql("SELECT count(*) FROM ward_indent WHERE location_id = ? AND supply_location_id = ? AND status = 'OPEN'").params(loc.id(), supplyId)
                .query(Long.class).single() > 0) return find(loc.id(), supplyId, wait);
        numbers.ensure(tenant, loc.facilityId(), SERIES, "IND");
        String number = numbers.next(tenant, loc.facilityId(), SERIES, new IstClock(clock).today()).toString();
        UUID id = Ids.newId();
        int made = jdbc.sql("""
                INSERT INTO ward_indent (id, tenant_id, facility_id, number, location_id, supply_location_id, auto, created_at, created_by, created_name)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT (location_id, supply_location_id) WHERE status = 'OPEN' DO NOTHING""")
            .params(id, tenant, loc.facilityId(), number, loc.id(), supplyId, auto, Timestamp.from(clock.instant()), by, byName).update();
        if (made == 0) return find(loc.id(), supplyId, wait);   // another movement made it a moment ago (its number is used, this one is skipped)
        audit.recordSystem(tenant, "par-levels", "stock.indent_raised", "ward_indent", id, Map.of("number", number, "location", loc.name(), "auto", auto));
        return id;
    }

    private UUID find(UUID locationId, UUID supplyId, boolean wait) {
        return jdbc.sql("SELECT id FROM ward_indent WHERE location_id = ? AND supply_location_id = ? AND status = 'OPEN' FOR SHARE" + (wait ? "" : " SKIP LOCKED"))
            .params(locationId, supplyId).query(UUID.class).optional().orElse(null);
    }
}
