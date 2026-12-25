package in.amracare.pharmacy;

import in.amracare.audit.AuditLog;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.identity.StaffNames;
import in.amracare.pharmacy.LedgerDtos.*;
import in.amracare.pharmacy.StockDtos.BaseUnit;
import in.amracare.pharmacy.StockDtos.ConversionPart;
import in.amracare.shared.Ids;
import in.amracare.shared.IstClock;
import in.amracare.shared.Money;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/**
 * DEV-036 stock balances and the stock ledger (handbook 9r). Every change of stock is a {@code stock_movement} row
 * (insert-only) and the matching change of a {@code stock_balance} row, in one transaction. Taking stock out locks the
 * balance rows it reads ({@code FOR UPDATE}, soonest expiry first, then batch id, so two requests never wait on each
 * other in opposite orders): a second counter asking for the last strip waits, then sees there is none (EC-23) and
 * gets {@code stock-insufficient}; {@link #available} lists other batches to offer. A balance never goes below zero
 * (EC-30; also a database check). An emergency ward issue without enough stock takes what there is and records the
 * rest as a flagged pending issue, settled automatically by the next receipt of that item at that location.
 * Expired batches are never taken out (only written off).
 */
@Service
public class StockLedger {
    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final Clock clock;

    private final ParCheck pars;

    StockLedger(JdbcClient jdbc, AuditLog audit, Clock clock, ParCheck pars) { this.jdbc = jdbc; this.audit = audit; this.clock = clock; this.pars = pars; }

    // ---------------------------------------------------------------- changing stock

    /** Stock coming in without a purchase (opening stock). Purchases (GRN) use {@link #receiveInternal}. */
    @Transactional
    public StockResult receive(CurrentUser user, UUID branch, ReceiveStock in) {
        Access.require(user, Permission.STOCK_ADJUST, branch);
        TenantScope.apply(jdbc, user.tenantId());
        Loc loc = location(in.locationId(), branch);
        Bat b = batch(in.batchId());
        UUID group = Ids.newId();
        BigDecimal cost = in.unitCost() == null ? null : new BigDecimal(in.unitCost()).movePointRight(2);
        receiveInternal(user.tenantId(), loc, b, in.qty(), cost, Kind.RECEIPT, in.reason().strip(), "opening", null, group, user.userId(), StaffNames.of(user));
        audit.record("stock.received", "stock_batch", b.id(), branch, Map.of("location", loc.name(), "qty", in.qty(), "reason", in.reason().strip()));
        return result(group, 0, null);
    }

    /** For purchases in this module: adds stock, records the movement, then settles pending issues it can. */
    void receiveInternal(UUID tenant, Loc loc, Bat b, long qty, BigDecimal unitCostPaise, Kind kind, String reason, String refType, UUID refId,
                         UUID group, String by, String byName) {
        long after = jdbc.sql("""
                INSERT INTO stock_balance (tenant_id, location_id, batch_id, item_id, qty_units, updated_at) VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT (location_id, batch_id) DO UPDATE SET qty_units = stock_balance.qty_units + EXCLUDED.qty_units, updated_at = EXCLUDED.updated_at
                RETURNING qty_units""")
            .params(tenant, loc.id(), b.id(), b.itemId(), qty, now()).query(Long.class).single();
        movement(tenant, loc, b, kind, qty, after, unitCostPaise, reason, refType, refId, group, by, byName);
        settlePending(tenant, loc, b.itemId(), group, by, byName);
    }

    @Transactional
    public StockResult issue(CurrentUser user, UUID branch, IssueStock in) {
        if (!Access.can(user, Permission.DISPENSE, branch)) Access.require(user, Permission.STOCK_ADJUST, branch);
        TenantScope.apply(jdbc, user.tenantId());
        Loc loc = location(in.locationId(), branch);
        UUID group = Ids.newId();
        take(user.tenantId(), loc, in.itemId(), in.batchId(), in.qty(), Kind.ISSUE, blank(in.reason()), "issue", null, group, user.userId(), StaffNames.of(user));
        audit.record("stock.issued", "stock_item", in.itemId(), branch, Map.of("location", loc.name(), "qty", in.qty()));
        return result(group, 0, null);
    }

    /** For dispensing (DEV-037) in this module: takes stock out with the given kind and reference. */
    List<Movement> takeInternal(UUID tenant, Loc loc, UUID itemId, UUID batchId, long qty, Kind kind, String reason, String refType, UUID refId,
                                UUID group, String by, String byName) {
        take(tenant, loc, itemId, batchId, qty, kind, reason, refType, refId, group, by, byName);
        return movements(group);
    }

    @Transactional
    public StockResult adjust(CurrentUser user, UUID branch, AdjustStock in) {
        Access.require(user, Permission.STOCK_ADJUST, branch);
        TenantScope.apply(jdbc, user.tenantId());
        if (in.delta() == 0) throw new UserError("no-change", "The change cannot be zero.");
        Loc loc = location(in.locationId(), branch);
        Bat b = batch(in.batchId());
        UUID group = Ids.newId();
        String by = user.userId(), name = StaffNames.of(user);
        if (in.delta() > 0) {
            long after = jdbc.sql("""
                    INSERT INTO stock_balance (tenant_id, location_id, batch_id, item_id, qty_units, updated_at) VALUES (?, ?, ?, ?, ?, ?)
                    ON CONFLICT (location_id, batch_id) DO UPDATE SET qty_units = stock_balance.qty_units + EXCLUDED.qty_units, updated_at = EXCLUDED.updated_at
                    RETURNING qty_units""").params(user.tenantId(), loc.id(), b.id(), b.itemId(), in.delta(), now()).query(Long.class).single();
            movement(user.tenantId(), loc, b, Kind.ADJUSTMENT, in.delta(), after, null, in.reason().strip(), "adjust", null, group, by, name);
        } else {
            long have = lockOne(loc.id(), b.id());
            if (have + in.delta() < 0) throw short_(have, b.batchNo());
            long after = decrease(loc.id(), b.id(), -in.delta());
            movement(user.tenantId(), loc, b, Kind.ADJUSTMENT, in.delta(), after, null, in.reason().strip(), "adjust", null, group, by, name);
        }
        audit.record("stock.adjusted", "stock_batch", b.id(), branch, Map.of("location", loc.name(), "delta", in.delta(), "reason", in.reason().strip()));
        return result(group, 0, null);
    }

    @Transactional
    public StockResult transfer(CurrentUser user, UUID branch, TransferStock in) {
        Access.require(user, Permission.STOCK_ADJUST, branch);
        TenantScope.apply(jdbc, user.tenantId());
        if (in.fromLocationId().equals(in.toLocationId())) throw new UserError("same-location", "Choose two different locations.");
        Loc from = location(in.fromLocationId(), branch), to = location(in.toLocationId(), branch);
        Bat b = batch(in.batchId());
        if (from.quarantine()) throw new UserError("location-quarantine", "Stock in quarantine is never moved back; it can only be written off.");
        if (!to.quarantine()) {
            if (b.expired(today())) throw new UserError("batch-expired", "Batch " + b.batchNo() + " has expired; it can only be written off.");
            if (recalled(b.id())) throw new UserError("batch-recalled", "Batch " + b.batchNo() + " has been recalled; it can only be written off.");
        }
        UUID group = Ids.newId();
        String by = user.userId(), name = StaffNames.of(user), reason = blank(in.reason());
        // lock both rows in a fixed order (location id), so two opposite transfers cannot wait on each other
        List<Loc> order = new ArrayList<>(List.of(from, to));
        order.sort(Comparator.comparing(Loc::id));
        for (Loc l : order) jdbc.sql("SELECT qty_units FROM stock_balance WHERE location_id = ? AND batch_id = ? FOR UPDATE").params(l.id(), b.id()).query(Long.class).optional();
        long have = jdbc.sql("SELECT qty_units FROM stock_balance WHERE location_id = ? AND batch_id = ?").params(from.id(), b.id()).query(Long.class).optional().orElse(0L);
        if (have < in.qty()) throw short_(have, b.batchNo());
        requireWhole(b.itemId(), in.qty());
        long outAfter = decrease(from.id(), b.id(), in.qty());
        movement(user.tenantId(), from, b, Kind.TRANSFER_OUT, -in.qty(), outAfter, null, reason, "transfer", null, group, by, name);
        long inAfter = jdbc.sql("""
                INSERT INTO stock_balance (tenant_id, location_id, batch_id, item_id, qty_units, updated_at) VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT (location_id, batch_id) DO UPDATE SET qty_units = stock_balance.qty_units + EXCLUDED.qty_units, updated_at = EXCLUDED.updated_at
                RETURNING qty_units""").params(user.tenantId(), to.id(), b.id(), b.itemId(), in.qty(), now()).query(Long.class).single();
        movement(user.tenantId(), to, b, Kind.TRANSFER_IN, in.qty(), inAfter, null, reason, "transfer", null, group, by, name);
        settlePending(user.tenantId(), to, b.itemId(), group, by, name);
        audit.record("stock.transferred", "stock_batch", b.id(), branch, Map.of("from", from.name(), "to", to.name(), "qty", in.qty()));
        return result(group, 0, null);
    }

    /** EC-30: a ward needs it now. What is in stock is issued; the rest becomes a flagged pending issue. */
    @Transactional
    public StockResult emergencyIssue(CurrentUser user, UUID branch, EmergencyIssue in) {
        if (!Access.can(user, Permission.BED_MANAGE, branch)) Access.require(user, Permission.STOCK_ADJUST, branch);
        TenantScope.apply(jdbc, user.tenantId());
        Loc loc = location(in.locationId(), branch);
        UUID group = Ids.newId();
        String by = user.userId(), name = StaffNames.of(user), reason = in.reason().strip();
        long available = lockAvailable(loc.id(), in.itemId()).stream().mapToLong(r -> r.qty).sum();
        long now = Math.min(available, in.qty());
        if (now > 0) take(user.tenantId(), loc, in.itemId(), null, now, Kind.ISSUE, reason, "emergency", null, group, by, name);
        long rest = in.qty() - now;
        UUID pendingId = null;
        if (rest > 0) {
            pendingId = Ids.newId();
            jdbc.sql("""
                INSERT INTO stock_pending_issue (id, tenant_id, facility_id, location_id, item_id, qty_units, reason, patient_id, flagged_at, flagged_by, flagged_name)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(pendingId, user.tenantId(), loc.facilityId(), loc.id(), in.itemId(), rest, reason, in.patientId(), now(), by, name).update();
        }
        audit.record("stock.emergency_issue", "stock_item", in.itemId(), branch, Map.of("location", loc.name(), "issued", now, "pending", rest, "reason", reason));
        return result(group, rest, pendingId);
    }

    // ---------------------------------------------------------------- reading

    @Transactional
    public List<Balance> balances(CurrentUser user, UUID branch, UUID itemId, UUID locationId, boolean includeEmpty) {
        requireRead(user, branch);
        TenantScope.apply(jdbc, user.tenantId());
        LocalDate today = today();
        return jdbc.sql("""
                SELECT b.location_id, l.name AS loc, b.item_id, i.name AS item, i.base_unit, b.batch_id, sb.batch_no, sb.expiry_date, b.qty_units,
                       sb.mrp_paise, p.name AS mrp_pack, p.units AS mrp_units, l.kind AS loc_kind,
                       EXISTS (SELECT 1 FROM stock_batch_recall r WHERE r.batch_id = b.batch_id) AS recalled
                  FROM stock_balance b JOIN stock_location l ON l.id = b.location_id JOIN stock_item i ON i.id = b.item_id
                  JOIN stock_batch sb ON sb.id = b.batch_id JOIN stock_pack p ON p.id = sb.mrp_pack_id
                 WHERE l.facility_id = ? AND (?::uuid IS NULL OR b.item_id = ?) AND (?::uuid IS NULL OR b.location_id = ?) AND (? OR b.qty_units > 0)
                 ORDER BY lower(i.name), l.name, sb.expiry_date, sb.batch_no LIMIT 500""")
            .params(branch, itemId, itemId, locationId, locationId, includeEmpty)
            .query((rs, n) -> {
                UUID item = rs.getObject("item_id", UUID.class);
                long qty = rs.getLong("qty_units");
                Money mrp = new Money(rs.getLong("mrp_paise"));
                LocalDate exp = rs.getObject("expiry_date", LocalDate.class);
                return new Balance(rs.getObject("location_id", UUID.class), rs.getString("loc"), item, rs.getString("item"),
                    BaseUnit.valueOf(rs.getString("base_unit")), rs.getObject("batch_id", UUID.class), rs.getString("batch_no"), exp, exp.isBefore(today), qty,
                    parts(item, qty), StockItems.rupees(mrp), rs.getString("mrp_pack"), StockItems.rupees(PackMath.unitPrice(mrp, rs.getInt("mrp_units"))),
                    rs.getBoolean("recalled"), "QUARANTINE".equals(rs.getString("loc_kind")));
            }).list();
    }

    /** EC-23: batches of an item at a location that can be taken now (in stock, not expired), soonest expiry first. */
    @Transactional
    public List<Balance> available(CurrentUser user, UUID branch, UUID itemId, UUID locationId) {
        return balances(user, branch, itemId, locationId, false).stream().filter(b -> !b.expired() && !b.recalled() && !b.quarantine()).sorted(Comparator.comparing(Balance::expiryDate)).toList();
    }

    @Transactional
    public List<Movement> history(CurrentUser user, UUID branch, UUID itemId, int limit) {
        requireRead(user, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return jdbc.sql(MOVEMENT + " WHERE m.item_id = ? AND m.facility_id = ? ORDER BY m.at DESC, m.id DESC LIMIT ?")
            .params(itemId, branch, Math.max(1, Math.min(limit, 500))).query((rs, n) -> movement(rs)).list();
    }

    @Transactional
    public List<Pending> pending(CurrentUser user, UUID branch, boolean includeSettled) {
        requireRead(user, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return jdbc.sql("""
                SELECT p.*, l.name AS loc, i.name AS item FROM stock_pending_issue p JOIN stock_location l ON l.id = p.location_id
                  JOIN stock_item i ON i.id = p.item_id WHERE p.facility_id = ? AND (? OR p.settled_at IS NULL) ORDER BY p.flagged_at DESC LIMIT 200""")
            .params(branch, includeSettled)
            .query((rs, n) -> new Pending(rs.getObject("id", UUID.class), rs.getObject("location_id", UUID.class), rs.getString("loc"),
                rs.getObject("item_id", UUID.class), rs.getString("item"), rs.getLong("qty_units"), rs.getString("reason"),
                rs.getObject("patient_id", UUID.class), rs.getTimestamp("flagged_at").toInstant(), rs.getString("flagged_name"),
                rs.getTimestamp("settled_at") == null ? null : rs.getTimestamp("settled_at").toInstant())).list();
    }

    // ---------------------------------------------------------------- helpers

    record Loc(UUID id, UUID facilityId, String name, String kind) {
        boolean quarantine() { return "QUARANTINE".equals(kind); }
    }
    record Bat(UUID id, UUID itemId, String batchNo, LocalDate expiry) {
        boolean expired(LocalDate today) { return expiry.isBefore(today); }
    }
    private record Row(UUID batchId, String batchNo, long qty) {}

    Loc location(UUID id, UUID branch) {
        Loc l = jdbc.sql("SELECT id, facility_id, name, active, kind FROM stock_location WHERE id = ?").param(id)
            .query((rs, n) -> rs.getBoolean("active") ? new Loc(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(5)) : null).optional()
            .orElseThrow(() -> new UserError("location-not-found", "That stock location was not found."));
        if (l == null) throw new UserError("location-inactive", "That stock location is switched off.");
        if (branch != null && !l.facilityId().equals(branch)) throw new UserError("location-other-branch", "That stock location belongs to another branch.");
        return l;
    }

    Bat batch(UUID id) {
        return jdbc.sql("SELECT id, item_id, batch_no, expiry_date FROM stock_batch WHERE id = ?").param(id)
            .query((rs, n) -> new Bat(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getObject(4, LocalDate.class))).optional()
            .orElseThrow(() -> new UserError("batch-not-found", "That batch was not found."));
    }

    /** Takes qty out: from one batch, or from the soonest-expiring batches first. Locks the rows it reads. */
    private void take(UUID tenant, Loc loc, UUID itemId, UUID batchId, long qty, Kind kind, String reason, String refType, UUID refId,
                      UUID group, String by, String byName) {
        requireWhole(itemId, qty);
        if (loc.quarantine()) throw new UserError("location-quarantine", "Stock in quarantine is never given out; it can only be written off.");
        if (batchId != null) {
            Bat b = batch(batchId);
            if (!b.itemId().equals(itemId)) throw new UserError("batch-not-found", "That batch is not one of this item's batches.");
            if (b.expired(today())) throw new UserError("batch-expired", "Batch " + b.batchNo() + " has expired; it can only be written off.");
            if (recalled(b.id())) throw new UserError("batch-recalled", "Batch " + b.batchNo() + " has been recalled; it can only be written off.");
            long have = lockOne(loc.id(), b.id());
            if (have < qty) throw short_(have, b.batchNo());
            long after = decrease(loc.id(), b.id(), qty);
            movement(tenant, loc, b, kind, -qty, after, null, reason, refType, refId, group, by, byName);
            return;
        }
        List<Row> rows = lockAvailable(loc.id(), itemId);
        long total = rows.stream().mapToLong(Row::qty).sum();
        if (total < qty) throw short_(total, null);
        long left = qty;
        for (Row r : rows) {
            if (left == 0) break;
            long n = Math.min(left, r.qty());
            long after = decrease(loc.id(), r.batchId(), n);
            movement(tenant, loc, batch(r.batchId()), kind, -n, after, null, reason, refType, refId, group, by, byName);
            left -= n;
        }
    }

    boolean counting(UUID locationId) {
        return jdbc.sql("SELECT count(*) FROM stock_count WHERE location_id = ? AND status IN ('OPEN', 'SUBMITTED')").param(locationId).query(Long.class).single() > 0;
    }

    /** DEV-038: the exclusive side of the location lock, for starting a count (waits for movements being saved there). */
    void lockForCount(UUID locationId) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))").param(locationId.toString()).query((rs, n) -> 1).list();
    }

    /** DEV-038: an approved count's difference for one batch (the location is frozen, so the balance is what was expected). */
    void countAdjustInternal(UUID tenant, Loc loc, Bat b, long delta, String reason, UUID countId, UUID group, String by, String byName) {
        if (delta == 0) return;
        long after;
        if (delta > 0) {
            after = jdbc.sql("""
                INSERT INTO stock_balance (tenant_id, location_id, batch_id, item_id, qty_units, updated_at) VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT (location_id, batch_id) DO UPDATE SET qty_units = stock_balance.qty_units + EXCLUDED.qty_units, updated_at = EXCLUDED.updated_at
                RETURNING qty_units""").params(tenant, loc.id(), b.id(), b.itemId(), delta, now()).query(Long.class).single();
        } else {
            long have = lockOne(loc.id(), b.id());
            if (have + delta < 0) throw short_(have, b.batchNo());
            after = decrease(loc.id(), b.id(), -delta);
        }
        movement(tenant, loc, b, Kind.ADJUSTMENT, delta, after, null, reason, "count", countId, group, by, byName);
    }

    /** DEV-038 EC-28: a sealed pack given back goes into its original batch. */
    void returnInternal(UUID tenant, Loc loc, Bat b, long qty, String reason, UUID returnId, UUID group, String by, String byName) {
        long after = jdbc.sql("""
                INSERT INTO stock_balance (tenant_id, location_id, batch_id, item_id, qty_units, updated_at) VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT (location_id, batch_id) DO UPDATE SET qty_units = stock_balance.qty_units + EXCLUDED.qty_units, updated_at = EXCLUDED.updated_at
                RETURNING qty_units""").params(tenant, loc.id(), b.id(), b.itemId(), qty, now()).query(Long.class).single();
        movement(tenant, loc, b, Kind.RETURN, qty, after, null, reason, "return", returnId, group, by, byName);
        settlePending(tenant, loc, b.itemId(), group, by, byName);
    }

    /**
     * DEV-055: moves qty of an item from one location to another, soonest expiry first, skipping expired and recalled
     * batches (an indent being issued). Balance rows are locked before they change; the lower location id first.
     */
    void transferItemInternal(UUID tenant, Loc from, Loc to, UUID itemId, long qty, String reason, String refType, UUID refId,
                              UUID group, String by, String byName) {
        if (from.quarantine() || to.quarantine()) throw new UserError("location-quarantine", "Stock in quarantine is never given out; it can only be written off.");
        requireWhole(itemId, qty);
        if (to.id().compareTo(from.id()) < 0)
            jdbc.sql("SELECT qty_units FROM stock_balance WHERE location_id = ? AND item_id = ? ORDER BY batch_id FOR UPDATE").params(to.id(), itemId).query(Long.class).list();
        List<Row> rows = lockAvailable(from.id(), itemId);
        long total = rows.stream().mapToLong(Row::qty).sum();
        if (total < qty) throw new UserError("stock-insufficient", "Only " + total + " left in " + from.name() + ". Give fewer or none.");
        long left = qty;
        for (Row r : rows) {
            if (left == 0) break;
            long n = Math.min(left, r.qty());
            Bat b = batch(r.batchId());
            long outAfter = decrease(from.id(), b.id(), n);
            movement(tenant, from, b, Kind.TRANSFER_OUT, -n, outAfter, null, reason, refType, refId, group, by, byName);
            long inAfter = jdbc.sql("""
                    INSERT INTO stock_balance (tenant_id, location_id, batch_id, item_id, qty_units, updated_at) VALUES (?, ?, ?, ?, ?, ?)
                    ON CONFLICT (location_id, batch_id) DO UPDATE SET qty_units = stock_balance.qty_units + EXCLUDED.qty_units, updated_at = EXCLUDED.updated_at
                    RETURNING qty_units""").params(tenant, to.id(), b.id(), b.itemId(), n, now()).query(Long.class).single();
            movement(tenant, to, b, Kind.TRANSFER_IN, n, inAfter, null, reason, refType, refId, group, by, byName);
            left -= n;
        }
        settlePending(tenant, to, itemId, group, by, byName);
    }

    boolean recalled(UUID batchId) {
        return jdbc.sql("SELECT count(*) FROM stock_batch_recall WHERE batch_id = ?").param(batchId).query(Long.class).single() > 0;
    }

    /**
     * DEV-037 EC-24: moves all of a batch at a location into the branch's quarantine location (expired or recalled
     * stock included). Returns the units moved; 0 when there were none.
     */
    long quarantineInternal(UUID tenant, Loc from, Loc quarantine, Bat b, String reason, UUID group, String by, String byName) {
        long have = lockOne(from.id(), b.id());
        if (have == 0) return 0;
        long outAfter = decrease(from.id(), b.id(), have);
        movement(tenant, from, b, Kind.TRANSFER_OUT, -have, outAfter, null, reason, "quarantine", null, group, by, byName);
        long inAfter = jdbc.sql("""
                INSERT INTO stock_balance (tenant_id, location_id, batch_id, item_id, qty_units, updated_at) VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT (location_id, batch_id) DO UPDATE SET qty_units = stock_balance.qty_units + EXCLUDED.qty_units, updated_at = EXCLUDED.updated_at
                RETURNING qty_units""").params(tenant, quarantine.id(), b.id(), b.itemId(), have, now()).query(Long.class).single();
        movement(tenant, quarantine, b, Kind.TRANSFER_IN, have, inAfter, null, reason, "quarantine", null, group, by, byName);
        return have;
    }

    /** DEV-037 EC-24: an approved write-off takes stock out whatever its expiry or recall. */
    void writeOffInternal(UUID tenant, Loc loc, Bat b, long qty, String reason, UUID refId, UUID group, String by, String byName) {
        long have = lockOne(loc.id(), b.id());
        if (have < qty) throw short_(have, b.batchNo());
        long after = decrease(loc.id(), b.id(), qty);
        movement(tenant, loc, b, Kind.WRITE_OFF, -qty, after, null, reason, "write-off", refId, group, by, byName);
    }

    /** In-stock, unexpired balances of an item at a location, locked, soonest expiry first then batch id. */
    private List<Row> lockAvailable(UUID locationId, UUID itemId) {
        return jdbc.sql("""
                SELECT b.batch_id, sb.batch_no, b.qty_units FROM stock_balance b JOIN stock_batch sb ON sb.id = b.batch_id
                 WHERE b.location_id = ? AND b.item_id = ? AND b.qty_units > 0 AND sb.expiry_date >= ?
                   AND NOT EXISTS (SELECT 1 FROM stock_batch_recall r WHERE r.batch_id = b.batch_id)
                 ORDER BY sb.expiry_date, b.batch_id FOR UPDATE OF b""")
            .params(locationId, itemId, today()).query((rs, n) -> new Row(rs.getObject(1, UUID.class), rs.getString(2), rs.getLong(3))).list();
    }

    private long lockOne(UUID locationId, UUID batchId) {
        return jdbc.sql("SELECT qty_units FROM stock_balance WHERE location_id = ? AND batch_id = ? FOR UPDATE").params(locationId, batchId)
            .query(Long.class).optional().orElse(0L);
    }

    private long decrease(UUID locationId, UUID batchId, long qty) {
        return jdbc.sql("UPDATE stock_balance SET qty_units = qty_units - ?, updated_at = ? WHERE location_id = ? AND batch_id = ? AND qty_units >= ? RETURNING qty_units")
            .params(qty, now(), locationId, batchId, qty).query(Long.class).optional()
            .orElseThrow(() -> new UserError("stock-insufficient", "Not enough stock."));   // cannot happen while the row is locked
    }

    private void requireWhole(UUID itemId, long qty) {
        boolean loose = jdbc.sql("SELECT allow_loose FROM stock_item WHERE id = ?").param(itemId).query(Boolean.class).optional()
            .orElseThrow(() -> new UserError("stock-item-not-found", "That item was not found."));
        List<PackMath.Pack> packs = packs(itemId);
        if (!PackMath.whole(qty, loose, packs))
            throw new UserError("not-whole-packs", "This item is not split below its smallest pack (" + packs.stream().mapToInt(PackMath.Pack::units).min().orElse(1) + ").");
    }

    private List<PackMath.Pack> packs(UUID itemId) {
        return jdbc.sql("SELECT name, units FROM stock_pack WHERE item_id = ? AND active").param(itemId)
            .query((rs, n) -> new PackMath.Pack(rs.getString(1), rs.getInt(2))).list();
    }

    private List<ConversionPart> parts(UUID itemId, long qty) {
        return PackMath.breakdown(qty, packs(itemId)).stream().map(p -> new ConversionPart(p.pack() == null ? null : p.pack().name(), p.count())).toList();
    }

    /** EC-30 settle: open pending issues for this item here, oldest first, each in full when stock allows. */
    private void settlePending(UUID tenant, Loc loc, UUID itemId, UUID group, String by, String byName) {
        record P(UUID id, long qty, String reason) {}
        List<P> open = jdbc.sql("""
                SELECT id, qty_units, reason FROM stock_pending_issue WHERE location_id = ? AND item_id = ? AND settled_at IS NULL
                 ORDER BY flagged_at, id FOR UPDATE SKIP LOCKED""").params(loc.id(), itemId)
            .query((rs, n) -> new P(rs.getObject(1, UUID.class), rs.getLong(2), rs.getString(3))).list();
        for (P p : open) {
            long available = lockAvailable(loc.id(), itemId).stream().mapToLong(Row::qty).sum();
            if (available < p.qty()) break;
            take(tenant, loc, itemId, null, p.qty(), Kind.PENDING_SETTLED, "Settles: " + p.reason(), "pending", p.id(), group, by, byName);
            jdbc.sql("UPDATE stock_pending_issue SET settled_at = ?, settled_group = ? WHERE id = ?").params(now(), group, p.id()).update();
        }
    }

    private void movement(UUID tenant, Loc loc, Bat b, Kind kind, long qty, long after, BigDecimal unitCostPaise, String reason, String refType,
                          UUID refId, UUID group, String by, String byName) {
        // DEV-038 EC-29: a location being counted is frozen. Movements take a shared lock on the location and a count's
        // start takes it exclusively, so a count's snapshot never misses a movement that is still being saved.
        jdbc.sql("SELECT pg_advisory_xact_lock_shared(hashtextextended(?, 0))").param(loc.id().toString()).query((rs, n) -> 1).list();
        if (!"count".equals(refType) && counting(loc.id()))
            throw new UserError("location-counting", loc.name() + " is being counted. Stock there cannot change until the count is approved, rejected or cancelled.");
        jdbc.sql("""
            INSERT INTO stock_movement (id, tenant_id, facility_id, location_id, item_id, batch_id, kind, qty_units, balance_after, unit_cost_paise,
                                        reason, ref_type, ref_id, group_id, at, by_user, by_name)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
            .params(Ids.newId(), tenant, loc.facilityId(), loc.id(), b.itemId(), b.id(), kind.name(), qty, after, unitCostPaise, reason, refType, refId,
                group, now(), by, byName).update();
        // DEV-055: stock leaving a ward store may put the item on the store's indent, in this same transaction
        if (qty < 0 && "WARD".equals(loc.kind())) pars.check(tenant, loc, b.itemId(), by, byName);
    }

    private static final String MOVEMENT = """
            SELECT m.*, i.name AS item, sb.batch_no, l.name AS loc FROM stock_movement m JOIN stock_item i ON i.id = m.item_id
              JOIN stock_batch sb ON sb.id = m.batch_id JOIN stock_location l ON l.id = m.location_id""";

    private List<Movement> movements(UUID group) {
        return jdbc.sql(MOVEMENT + " WHERE m.group_id = ? ORDER BY m.at, m.id").param(group).query((rs, n) -> movement(rs)).list();
    }

    private static Movement movement(java.sql.ResultSet rs) throws java.sql.SQLException {
        BigDecimal cost = rs.getBigDecimal("unit_cost_paise");
        return new Movement(rs.getObject("id", UUID.class), rs.getTimestamp("at").toInstant(), Kind.valueOf(rs.getString("kind")),
            rs.getObject("item_id", UUID.class), rs.getString("item"), rs.getObject("batch_id", UUID.class), rs.getString("batch_no"),
            rs.getObject("location_id", UUID.class), rs.getString("loc"), rs.getLong("qty_units"), rs.getLong("balance_after"),
            cost == null ? null : cost.movePointLeft(2).setScale(4, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString(),
            rs.getString("reason"), rs.getString("ref_type"), rs.getObject("ref_id", UUID.class), rs.getString("by_name"));
    }

    private StockResult result(UUID group, long pending, UUID pendingId) { return new StockResult(group, movements(group), pending, pendingId); }

    private static UserError short_(long have, String batchNo) {
        return new UserError("stock-insufficient", (batchNo == null ? "Only " + have + " left here" : "Only " + have + " left of batch " + batchNo + " here")
            + ". Choose another batch or a smaller quantity.");
    }

    private Timestamp now() { return Timestamp.from(clock.instant()); }
    private LocalDate today() { return new IstClock(clock).today(); }
    private static String blank(String s) { return s == null || s.isBlank() ? null : s.strip(); }

    private static void requireRead(CurrentUser user, UUID branch) {
        for (Permission p : List.of(Permission.STOCK_READ, Permission.DISPENSE, Permission.STOCK_ADJUST))
            if (Access.can(user, p, branch)) return;
        Access.require(user, Permission.DRUG_MANAGE, branch);
    }
}
