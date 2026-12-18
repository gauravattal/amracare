package in.amracare.pharmacy;

import in.amracare.audit.AuditLog;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.identity.StaffNames;
import in.amracare.pharmacy.ReturnCountDtos.*;
import in.amracare.pharmacy.StockDtos.BaseUnit;
import in.amracare.shared.Ids;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.*;
import java.util.*;

/**
 * DEV-038 stock counts (EC-29, handbook 9u). Starting a count freezes the location (no stock moves in or out, see
 * {@link StockLedger}) and records each batch's balance as expected. The counters enter what they find without seeing
 * the expected numbers (a blind count), may add batches they find that were not listed, and submit. Someone with
 * STOCK_APPROVE who did not start it approves (each difference becomes an ADJUSTMENT movement) or rejects; either ends
 * the freeze, as does cancelling.
 */
@Service
public class StockCounts {
    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final Clock clock;
    private final StockLedger ledger;

    StockCounts(JdbcClient jdbc, AuditLog audit, Clock clock, StockLedger ledger) { this.jdbc = jdbc; this.audit = audit; this.clock = clock; this.ledger = ledger; }

    @Transactional
    public StockCount start(CurrentUser user, UUID branch, StartCount in) {
        Access.require(user, Permission.STOCK_ADJUST, branch);
        TenantScope.apply(jdbc, user.tenantId());
        StockLedger.Loc loc = ledger.location(in.locationId(), branch);
        ledger.lockForCount(loc.id());   // waits for movements being saved here; new ones then see the count and stop
        UUID id = Ids.newId();
        try {
            jdbc.sql("""
                INSERT INTO stock_count (id, tenant_id, facility_id, location_id, status, started_at, started_by, started_name)
                VALUES (?, ?, ?, ?, 'OPEN', ?, ?, ?)""").params(id, user.tenantId(), branch, loc.id(), now(), user.userId(), StaffNames.of(user)).update();
        } catch (DuplicateKeyException e) {
            throw new UserError("count-open", loc.name() + " already has a count open or waiting for approval.");
        }
        int n = jdbc.sql("""
                INSERT INTO stock_count_line (id, tenant_id, count_id, item_id, batch_id, expected_units)
                SELECT gen_random_uuid(), ?, ?, item_id, batch_id, qty_units FROM stock_balance WHERE location_id = ? AND qty_units > 0""")
            .params(user.tenantId(), id, loc.id()).update();
        audit.record("stock.count_started", "stock_count", id, branch, Map.of("location", loc.name(), "batches", n));
        return count(id);
    }

    @Transactional
    public StockCount record(CurrentUser user, UUID branch, UUID id, CountEntries in) {
        Access.require(user, Permission.STOCK_ADJUST, branch);
        TenantScope.apply(jdbc, user.tenantId());
        var c = head(id, branch);
        if (!c.status().equals("OPEN")) throw new UserError("count-not-open", "This count is no longer open.");
        for (CountEntry e : in.entries()) {
            if (e.lineId() != null) {
                int n = jdbc.sql("UPDATE stock_count_line SET counted_units = ? WHERE id = ? AND count_id = ?").params(e.counted(), e.lineId(), id).update();
                if (n == 0) throw new UserError("count-line-not-found", "A line is not part of this count.");
            } else if (e.batchId() != null) {
                StockLedger.Bat b = ledger.batch(e.batchId());
                long expected = jdbc.sql("SELECT coalesce(max(qty_units), 0) FROM stock_balance WHERE location_id = ? AND batch_id = ?").params(c.location(), b.id())
                    .query(Long.class).single();
                try {
                    jdbc.sql("INSERT INTO stock_count_line (id, tenant_id, count_id, item_id, batch_id, expected_units, counted_units) VALUES (?, ?, ?, ?, ?, ?, ?)")
                        .params(Ids.newId(), user.tenantId(), id, b.itemId(), b.id(), expected, e.counted()).update();
                } catch (DuplicateKeyException x) {
                    jdbc.sql("UPDATE stock_count_line SET counted_units = ? WHERE count_id = ? AND batch_id = ?").params(e.counted(), id, b.id()).update();
                }
            } else throw new UserError("bad-request", "Each entry needs a line or a batch.");
        }
        return count(id);
    }

    @Transactional
    public StockCount submit(CurrentUser user, UUID branch, UUID id, CountVersion in) {
        Access.require(user, Permission.STOCK_ADJUST, branch);
        TenantScope.apply(jdbc, user.tenantId());
        var c = head(id, branch);
        if (!c.status().equals("OPEN")) throw new UserError("count-not-open", "This count is no longer open.");
        long missing = jdbc.sql("SELECT count(*) FROM stock_count_line WHERE count_id = ? AND counted_units IS NULL").param(id).query(Long.class).single();
        if (missing > 0) throw new UserError("count-incomplete", missing + " batches are not counted yet. Enter 0 for a batch that is not there.");
        int n = jdbc.sql("UPDATE stock_count SET status = 'SUBMITTED', submitted_at = ?, submitted_name = ?, version = version + 1 WHERE id = ? AND version = ? AND status = 'OPEN'")
            .params(now(), StaffNames.of(user), id, in.version()).update();
        if (n == 0) throw new UserError("count-changed", "This count was changed. Reload and try again.");
        audit.record("stock.count_submitted", "stock_count", id, branch, Map.of());
        return count(id);
    }

    @Transactional
    public StockCount decide(CurrentUser user, UUID branch, UUID id, CountDecision in) {
        Access.require(user, Permission.STOCK_APPROVE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        var c = head(id, branch);
        if (!c.status().equals("SUBMITTED")) throw new UserError("count-not-submitted", "Only a submitted count can be approved or rejected.");
        if (c.startedBy().equals(user.userId())) throw new UserError("approver-same-person", "Someone other than the person who started the count must decide.");
        UUID group = null;
        StockCount full = count(id);
        if (in.approve()) {
            group = Ids.newId();
            StockLedger.Loc loc = ledger.location(c.location(), branch);
            for (CountLine l : full.lines())
                ledger.countAdjustInternal(user.tenantId(), loc, ledger.batch(l.batchId()), l.difference(), "Stock count", id, group, user.userId(), StaffNames.of(user));
        }
        int n = jdbc.sql("""
                UPDATE stock_count SET status = ?, decided_at = ?, decided_by = ?, decided_name = ?, decision_note = ?, group_id = ?, version = version + 1
                 WHERE id = ? AND version = ? AND status = 'SUBMITTED'""")
            .params(in.approve() ? "APPROVED" : "REJECTED", now(), user.userId(), StaffNames.of(user), in.note() == null || in.note().isBlank() ? null : in.note().strip(),
                group, id, in.version()).update();
        if (n == 0) throw new UserError("count-changed", "This count was changed. Reload and try again.");
        long net = full.lines().stream().mapToLong(CountLine::difference).sum();
        audit.record(in.approve() ? "stock.count_approved" : "stock.count_rejected", "stock_count", id, branch, Map.of("netDifference", net));
        return count(id);
    }

    @Transactional
    public StockCount cancel(CurrentUser user, UUID branch, UUID id, CountVersion in) {
        Access.require(user, Permission.STOCK_ADJUST, branch);
        TenantScope.apply(jdbc, user.tenantId());
        head(id, branch);
        int n = jdbc.sql("UPDATE stock_count SET status = 'CANCELLED', decided_at = ?, decided_by = ?, decided_name = ?, version = version + 1 WHERE id = ? AND version = ? AND status IN ('OPEN', 'SUBMITTED')")
            .params(now(), user.userId(), StaffNames.of(user), id, in.version()).update();
        if (n == 0) throw new UserError("count-changed", "This count was changed or has ended. Reload and try again.");
        audit.record("stock.count_cancelled", "stock_count", id, branch, Map.of());
        return count(id);
    }

    @Transactional
    public List<StockCount> counts(CurrentUser user, UUID branch) {
        requireRead(user, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return jdbc.sql("SELECT id FROM stock_count WHERE facility_id = ? ORDER BY (status IN ('OPEN', 'SUBMITTED')) DESC, started_at DESC LIMIT 30").param(branch)
            .query(UUID.class).list().stream().map(this::count).toList();
    }

    @Transactional
    public StockCount get(CurrentUser user, UUID branch, UUID id) {
        requireRead(user, branch);
        TenantScope.apply(jdbc, user.tenantId());
        head(id, branch);
        return count(id);
    }

    private record Head(UUID location, String status, String startedBy) {}

    private Head head(UUID id, UUID branch) {
        return jdbc.sql("SELECT location_id, status, started_by, facility_id FROM stock_count WHERE id = ?").param(id)
            .query((rs, n) -> rs.getObject(4, UUID.class).equals(branch) ? new Head(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3)) : null)
            .optional().filter(Objects::nonNull).orElseThrow(() -> new UserError("count-not-found", "That count was not found at this branch."));
    }

    private StockCount count(UUID id) {
        String status = jdbc.sql("SELECT status FROM stock_count WHERE id = ?").param(id).query(String.class).single();
        boolean blind = status.equals("OPEN");
        var lines = jdbc.sql("""
                SELECT l.*, i.name, i.base_unit, b.batch_no, b.expiry_date FROM stock_count_line l JOIN stock_item i ON i.id = l.item_id
                  JOIN stock_batch b ON b.id = l.batch_id WHERE l.count_id = ? ORDER BY lower(i.name), b.expiry_date, b.batch_no""").param(id)
            .query((rs, n) -> {
                long expected = rs.getLong("expected_units");
                long counted = rs.getLong("counted_units");
                Long c = rs.wasNull() ? null : counted;
                return new CountLine(rs.getObject("id", UUID.class), rs.getObject("item_id", UUID.class), rs.getString("name"), rs.getObject("batch_id", UUID.class),
                    rs.getString("batch_no"), YearMonth.from(rs.getObject("expiry_date", LocalDate.class)).toString(), BaseUnit.valueOf(rs.getString("base_unit")),
                    blind ? null : expected, c, blind || c == null ? null : c - expected);
            }).list();
        return jdbc.sql("SELECT c.*, l.name AS loc FROM stock_count c JOIN stock_location l ON l.id = c.location_id WHERE c.id = ?").param(id)
            .query((rs, n) -> new StockCount(id, rs.getObject("location_id", UUID.class), rs.getString("loc"), CountStatus.valueOf(rs.getString("status")),
                rs.getTimestamp("started_at").toInstant(), rs.getString("started_name"), ts(rs.getTimestamp("submitted_at")), rs.getString("submitted_name"),
                ts(rs.getTimestamp("decided_at")), rs.getString("decided_name"), rs.getString("decision_note"), rs.getInt("version"), lines)).single();
    }

    private static Instant ts(Timestamp t) { return t == null ? null : t.toInstant(); }
    private Timestamp now() { return Timestamp.from(clock.instant()); }

    private static void requireRead(CurrentUser user, UUID branch) {
        if (!Access.can(user, Permission.STOCK_ADJUST, branch)) Access.require(user, Permission.STOCK_APPROVE, branch);
    }
}
