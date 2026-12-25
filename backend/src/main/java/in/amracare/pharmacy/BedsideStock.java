package in.amracare.pharmacy;

import in.amracare.pharmacy.LedgerDtos.Kind;
import in.amracare.pharmacy.LedgerDtos.Movement;
import in.amracare.shared.IstClock;
import in.amracare.shared.Money;
import in.amracare.shared.UserError;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * DEV-054 consumables used at the bedside (handbook 9an). The in-patient module takes stock out of a ward sub-store and
 * charges the patient in the same transaction: every method here joins the caller's transaction and never starts one.
 * The caller has checked the permission and set the tenant scope. Only consumables and other non-medicine items go out
 * this way; medicines go through orders and the pharmacy. The ledger's rules all hold: the balance row lock, soonest
 * expiry first, no expired or recalled batches, no quarantine, no movement while the location is counted.
 */
@Service
public class BedsideStock {
    private final JdbcClient jdbc;
    private final StockLedger ledger;
    private final Clock clock;

    BedsideStock(JdbcClient jdbc, StockLedger ledger, Clock clock) { this.jdbc = jdbc; this.ledger = ledger; this.clock = clock; }

    /** What was scanned or picked: the item, and how many base units that is. */
    public record Pick(UUID itemId, String itemName, long units) {}

    /** One batch taken out: its units, the price charged (from the batch MRP, never above it), the item's GST rate and HSN code. */
    public record Taken(UUID movementId, UUID itemId, String itemName, UUID batchId, String batchNo, long units, long pricePaise,
                        BigDecimal gstRate, String hsnCode) {}

    /** A consumable with usable stock at a location, for picking by hand. */
    public record Usable(UUID itemId, String name, String baseUnit, long available, long unitPricePaise) {}

    /** A barcode is one pack of one item: qty packs of it. Or an item picked by hand: qty base units. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Pick resolve(String barcode, UUID itemId, int qty) {
        if ((barcode == null || barcode.isBlank()) == (itemId == null))
            throw new UserError("consumable-pick", "Scan the item's barcode or choose the item.");
        record It(UUID id, String name, String kind, boolean active, long units) {}
        It it;
        if (barcode != null && !barcode.isBlank()) {
            String code = barcode.strip();
            it = jdbc.sql("SELECT i.id, i.name, i.kind, i.active, p.units FROM stock_pack p JOIN stock_item i ON i.id = p.item_id WHERE p.barcode = ?").param(code)
                .query((rs, n) -> new It(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getBoolean(4), rs.getLong(5))).optional()
                .orElseThrow(() -> new UserError("barcode-unknown", "No item has the barcode " + code + "."));
        } else {
            it = jdbc.sql("SELECT id, name, kind, active, 1 FROM stock_item WHERE id = ?").param(itemId)
                .query((rs, n) -> new It(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getBoolean(4), 1L)).optional()
                .orElseThrow(() -> new UserError("stock-item-not-found", "That item was not found."));
        }
        if ("MEDICINE".equals(it.kind()))
            throw new UserError("consumable-only", it.name() + " is a medicine: give it through a medicine order and the pharmacy, not as a consumable.");
        if (!it.active()) throw new UserError("stock-item-inactive", it.name() + " is switched off.");
        return new Pick(it.id(), it.name(), it.units() * qty);
    }

    /** Takes the units out of the location (an ISSUE movement, reference {@code bedside}) and prices each batch. */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Taken> take(UUID tenant, UUID branch, UUID locationId, Pick pick, UUID refId, UUID group, String by, String byName) {
        StockLedger.Loc loc = ledger.location(locationId, branch);
        var item = jdbc.sql("SELECT gst_rate, hsn_code FROM stock_item WHERE id = ?").param(pick.itemId())
            .query((rs, n) -> new Object[]{rs.getBigDecimal(1), rs.getString(2)}).single();
        List<Movement> moves = ledger.takeInternal(tenant, loc, pick.itemId(), null, pick.units(), Kind.ISSUE, "Used at the bedside", "bedside", refId, group, by, byName);
        List<Taken> out = new ArrayList<>();
        for (Movement m : moves) {
            long units = -m.qty();
            out.add(new Taken(m.id(), pick.itemId(), pick.itemName(), m.batchId(), m.batchNo(), units, price(m.batchId(), units), (BigDecimal) item[0], (String) item[1]));
        }
        return out;
    }

    /** Puts units of one batch back where they came from (a RETURN movement, reference {@code bedside-undo}). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void putBack(UUID tenant, UUID branch, UUID locationId, UUID batchId, long units, String reason, UUID refId, UUID group, String by, String byName) {
        StockLedger.Loc loc = ledger.location(locationId, branch);
        ledger.receiveInternal(tenant, loc, ledger.batch(batchId), units, null, Kind.RETURN, reason, "bedside-undo", refId, group, by, byName);
    }

    /** Consumables and other items with unexpired, unrecalled stock at the location, by name. */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Usable> usable(UUID branch, UUID locationId, String q) {
        ledger.location(locationId, branch);
        String like = q == null || q.isBlank() ? "%" : "%" + q.strip().toLowerCase().replace("%", "") + "%";
        return jdbc.sql("""
                SELECT i.id, i.name, i.base_unit, sum(sb.qty_units) AS qty,
                       min(floor(b.mrp_paise::numeric / p.units)) AS unit_price
                  FROM stock_balance sb JOIN stock_item i ON i.id = sb.item_id JOIN stock_batch b ON b.id = sb.batch_id
                  JOIN stock_pack p ON p.id = b.mrp_pack_id
                 WHERE sb.location_id = ? AND sb.qty_units > 0 AND i.kind <> 'MEDICINE' AND i.active AND b.expiry_date >= ?
                   AND NOT EXISTS (SELECT 1 FROM stock_batch_recall r WHERE r.batch_id = b.id) AND lower(i.name) LIKE ?
                 GROUP BY i.id, i.name, i.base_unit ORDER BY lower(i.name) LIMIT 50""").params(locationId, new IstClock(clock).today(), like)
            .query((rs, n) -> new Usable(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getLong(4), rs.getLong(5))).list();
    }

    private long price(UUID batchId, long units) {
        var mrp = jdbc.sql("SELECT b.mrp_paise, p.units FROM stock_batch b JOIN stock_pack p ON p.id = b.mrp_pack_id WHERE b.id = ?").param(batchId)
            .query((rs, n) -> new long[]{rs.getLong(1), rs.getInt(2)}).single();
        return PackMath.price(units, new Money(mrp[0]), (int) mrp[1]).paise();
    }
}
