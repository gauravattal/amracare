package in.amracare.pharmacy;

import in.amracare.audit.AuditLog;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.identity.StaffNames;
import in.amracare.pharmacy.IndentDtos.*;
import in.amracare.pharmacy.StockDtos.BaseUnit;
import in.amracare.shared.Ids;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.*;

/**
 * DEV-055 ward sub-store par levels and indents (handbook 9ao). Par levels (STOCK_ADJUST or DRUG_MANAGE) say what a
 * ward store keeps and which store supplies it; the ledger's {@link ParCheck} puts an item on the open indent when its
 * usable stock falls below the minimum. Nurses (BED_MANAGE) ask for more by hand. The store (STOCK_ADJUST) issues an
 * indent: the stock moves as transfers through the ledger and the indent closes; or cancels it with a note.
 */
@Service
public class Indents {
    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final StockLedger ledger;
    private final ParCheck pars;
    private final Clock clock;

    Indents(JdbcClient jdbc, AuditLog audit, StockLedger ledger, ParCheck pars, Clock clock) {
        this.jdbc = jdbc; this.audit = audit; this.ledger = ledger; this.pars = pars; this.clock = clock;
    }

    // ---------------------------------------------------------------- par levels

    @Transactional(readOnly = true)
    public List<Par> pars(CurrentUser user, UUID branch, UUID locationId) {
        requireRead(user, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return jdbc.sql("""
                SELECT p.*, l.name AS loc, i.name AS item, i.base_unit, s.name AS supply FROM substore_par p
                  JOIN stock_location l ON l.id = p.location_id JOIN stock_item i ON i.id = p.item_id JOIN stock_location s ON s.id = p.supply_location_id
                 WHERE l.facility_id = ? AND (?::uuid IS NULL OR p.location_id = ?::uuid) ORDER BY lower(l.name), lower(i.name)""")
            .params(branch, locationId, locationId).query((rs, n) -> par(rs)).list();
    }

    @Transactional
    public Par setPar(CurrentUser user, UUID branch, ParInput in) {
        if (!Access.can(user, Permission.STOCK_ADJUST, branch)) Access.require(user, Permission.DRUG_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        StockLedger.Loc loc = ledger.location(in.locationId(), branch), supply = ledger.location(in.supplyLocationId(), branch);
        if (!"WARD".equals(loc.kind())) throw new UserError("par-not-ward", "Par levels are for ward stores. " + loc.name() + " is not one.");
        if (loc.id().equals(supply.id())) throw new UserError("same-location", "A ward store cannot supply itself.");
        if (supply.quarantine()) throw new UserError("location-quarantine", "Quarantine never supplies a ward.");
        if (in.parUnits() <= in.minUnits()) throw new UserError("par-below-min", "The par level must be more than the minimum.");
        String item = jdbc.sql("SELECT name FROM stock_item WHERE id = ?").param(in.itemId()).query(String.class).optional()
            .orElseThrow(() -> new UserError("stock-item-not-found", "That item was not found."));
        boolean active = in.active() == null || in.active();
        var now = Timestamp.from(clock.instant());
        Integer version = jdbc.sql("SELECT version FROM substore_par WHERE location_id = ? AND item_id = ? FOR UPDATE").params(loc.id(), in.itemId())
            .query(Integer.class).optional().orElse(null);
        if (version == null) {
            jdbc.sql("INSERT INTO substore_par (tenant_id, location_id, item_id, supply_location_id, min_units, par_units, active, updated_at, updated_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)")
                .params(user.tenantId(), loc.id(), in.itemId(), supply.id(), in.minUnits(), in.parUnits(), active, now, user.userId()).update();
        } else {
            if (in.version() != null && in.version().intValue() != version) throw new UserError("par-changed", "Someone changed this par level. Look again.");
            jdbc.sql("UPDATE substore_par SET supply_location_id = ?, min_units = ?, par_units = ?, active = ?, version = version + 1, updated_at = ?, updated_by = ? WHERE location_id = ? AND item_id = ?")
                .params(supply.id(), in.minUnits(), in.parUnits(), active, now, user.userId(), loc.id(), in.itemId()).update();
        }
        audit.record("stock.par_set", "stock_location", loc.id(), branch, Map.of("item", item, "supply", supply.name(), "min", in.minUnits(), "par", in.parUnits(), "active", active));
        if (active) pars.check(user.tenantId(), loc, in.itemId(), user.userId(), StaffNames.of(user));   // already below: on the indent now
        return pars(user, branch, loc.id()).stream().filter(p -> p.itemId().equals(in.itemId())).findFirst().orElseThrow();
    }

    // ---------------------------------------------------------------- indents

    @Transactional(readOnly = true)
    public List<Indent> list(CurrentUser user, UUID branch, Status status) {
        requireRead(user, branch);
        TenantScope.apply(jdbc, user.tenantId());
        Status s = status == null ? Status.OPEN : status;
        List<UUID> ids = jdbc.sql("SELECT id FROM ward_indent WHERE facility_id = ? AND status = ? ORDER BY created_at DESC, id LIMIT 100")
            .params(branch, s.name()).query(UUID.class).list();
        return ids.stream().map(this::load).toList();
    }

    @Transactional(readOnly = true)
    public Indent get(CurrentUser user, UUID branch, UUID id) {
        requireRead(user, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return mine(branch, id);
    }

    @Transactional
    public Indent request(CurrentUser user, UUID branch, Request in) {
        if (!Access.can(user, Permission.BED_MANAGE, branch)) Access.require(user, Permission.STOCK_ADJUST, branch);
        TenantScope.apply(jdbc, user.tenantId());
        StockLedger.Loc loc = ledger.location(in.locationId(), branch);
        if (!"WARD".equals(loc.kind())) throw new UserError("par-not-ward", "Indents are for ward stores. " + loc.name() + " is not one.");
        UUID supplyId = in.supplyLocationId() != null ? in.supplyLocationId()
            : jdbc.sql("SELECT supply_location_id FROM substore_par WHERE location_id = ? AND item_id = ? AND active").params(loc.id(), in.itemId()).query(UUID.class).optional()
                .orElseThrow(() -> new UserError("supply-needed", "Choose the store that should send it."));
        StockLedger.Loc supply = ledger.location(supplyId, branch);
        if (supply.id().equals(loc.id()) || supply.quarantine()) throw new UserError("same-location", "Choose another store to send it.");
        var it = jdbc.sql("SELECT name, active, kind FROM stock_item WHERE id = ?").param(in.itemId()).query((rs, n) -> new Object[]{rs.getString(1), rs.getBoolean(2)}).optional()
            .orElseThrow(() -> new UserError("stock-item-not-found", "That item was not found."));
        if (!(Boolean) it[1]) throw new UserError("stock-item-inactive", it[0] + " is switched off.");
        long units = pars.wholePacks(in.itemId(), in.units());
        String by = user.userId(), byName = StaffNames.of(user);
        UUID indent = pars.openIndent(user.tenantId(), loc, supply.id(), false, by, byName, true);
        if (indent == null) indent = pars.openIndent(user.tenantId(), loc, supply.id(), false, by, byName, true);   // the one we waited for was issued meanwhile
        jdbc.sql("""
                INSERT INTO ward_indent_line (id, tenant_id, indent_id, item_id, requested_units, auto, note, added_at, added_by) VALUES (?, ?, ?, ?, ?, false, ?, ?, ?)
                ON CONFLICT (indent_id, item_id) DO UPDATE SET requested_units = ward_indent_line.requested_units + EXCLUDED.requested_units""")
            .params(Ids.newId(), user.tenantId(), indent, in.itemId(), units, blank(in.note()), Timestamp.from(clock.instant()), by).update();
        audit.record("stock.indent_requested", "ward_indent", indent, branch, Map.of("location", loc.name(), "item", (String) it[0], "units", units));
        return load(indent);
    }

    @Transactional
    public Indent issue(CurrentUser user, UUID branch, UUID id, Issue in) {
        Access.require(user, Permission.STOCK_ADJUST, branch);
        TenantScope.apply(jdbc, user.tenantId());
        var head = lockOpen(branch, id);
        StockLedger.Loc ward = ledger.location((UUID) head[0], branch), supply = ledger.location((UUID) head[1], branch);
        record L(UUID itemId, String name, long requested) {}
        Map<UUID, L> lines = new LinkedHashMap<>();
        jdbc.sql("SELECT l.id, l.item_id, i.name, l.requested_units FROM ward_indent_line l JOIN stock_item i ON i.id = l.item_id WHERE l.indent_id = ? ORDER BY lower(i.name)").param(id)
            .query((rs, n) -> lines.put(rs.getObject(1, UUID.class), new L(rs.getObject(2, UUID.class), rs.getString(3), rs.getLong(4)))).list();
        Map<UUID, Long> give = new HashMap<>();
        for (IssueLine l : in.lines()) {
            L line = lines.get(l.lineId());
            if (line == null) throw new UserError("indent-line-not-found", "That line is not on this indent.");
            if (l.units() > line.requested()) throw new UserError("issue-too-many", "Give at most the " + line.requested() + " asked for " + line.name() + ".");
            give.put(l.lineId(), l.units());
        }
        if (give.values().stream().mapToLong(Long::longValue).sum() == 0) throw new UserError("indent-nothing", "Give at least one item, or cancel the indent.");
        UUID group = Ids.newId();
        String by = user.userId(), byName = StaffNames.of(user);
        String number = (String) head[2];
        Timestamp now = Timestamp.from(clock.instant());
        jdbc.sql("UPDATE ward_indent SET status = 'ISSUED', closed_at = ?, closed_by = ?, closed_name = ? WHERE id = ?").params(now, by, byName, id).update();
        long total = 0;
        for (var e : lines.entrySet()) {
            long units = give.getOrDefault(e.getKey(), 0L);
            if (units > 0) {
                try {
                    ledger.transferItemInternal(user.tenantId(), supply, ward, e.getValue().itemId(), units, "Indent " + number, "indent", id, group, by, byName);
                } catch (UserError x) {
                    throw new UserError(x.code(), e.getValue().name() + ": " + x.getMessage());
                }
            }
            jdbc.sql("UPDATE ward_indent_line SET issued_units = ? WHERE id = ?").params(units, e.getKey()).update();
            total += units;
        }
        audit.record("stock.indent_issued", "ward_indent", id, branch, Map.of("number", number, "from", supply.name(), "to", ward.name(), "units", total));
        // anything given short, or used at the ward while this was issued, may leave the store below its minimum: a new indent at once
        for (UUID item : jdbc.sql("SELECT item_id FROM substore_par WHERE location_id = ? AND active").param(ward.id()).query(UUID.class).list())
            pars.check(user.tenantId(), ward, item, by, byName);
        return load(id);
    }

    @Transactional
    public Indent cancel(CurrentUser user, UUID branch, UUID id, Cancel in) {
        Access.require(user, Permission.STOCK_ADJUST, branch);
        TenantScope.apply(jdbc, user.tenantId());
        var head = lockOpen(branch, id);
        jdbc.sql("UPDATE ward_indent SET status = 'CANCELLED', closed_at = ?, closed_by = ?, closed_name = ?, close_note = ? WHERE id = ?")
            .params(Timestamp.from(clock.instant()), user.userId(), StaffNames.of(user), in.note().strip(), id).update();
        audit.record("stock.indent_cancelled", "ward_indent", id, branch, Map.of("number", (String) head[2], "note", in.note().strip()));
        return load(id);
    }

    // ---------------------------------------------------------------- helpers

    private static void requireRead(CurrentUser user, UUID branch) {
        if (Access.can(user, Permission.STOCK_READ, branch) || Access.can(user, Permission.BED_MANAGE, branch)) return;
        if (!Access.can(user, Permission.STOCK_ADJUST, branch)) Access.require(user, Permission.DRUG_MANAGE, branch);
    }

    private Object[] lockOpen(UUID branch, UUID id) {
        var head = jdbc.sql("SELECT location_id, supply_location_id, number, status FROM ward_indent WHERE id = ? AND facility_id = ? FOR UPDATE").params(id, branch)
            .query((rs, n) -> new Object[]{rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4)}).optional()
            .orElseThrow(() -> new UserError("indent-not-found", "That indent was not found."));
        if (!"OPEN".equals(head[3])) throw new UserError("indent-not-open", "Indent " + head[2] + " has already been issued or cancelled.");
        return head;
    }

    private Indent mine(UUID branch, UUID id) {
        long n = jdbc.sql("SELECT count(*) FROM ward_indent WHERE id = ? AND facility_id = ?").params(id, branch).query(Long.class).single();
        if (n == 0) throw new UserError("indent-not-found", "That indent was not found.");
        return load(id);
    }

    private Indent load(UUID id) {
        return jdbc.sql("""
                SELECT w.*, l.name AS loc, s.name AS supply FROM ward_indent w JOIN stock_location l ON l.id = w.location_id
                  JOIN stock_location s ON s.id = w.supply_location_id WHERE w.id = ?""").param(id)
            .query((rs, n) -> {
                UUID loc = rs.getObject("location_id", UUID.class), supply = rs.getObject("supply_location_id", UUID.class);
                Timestamp closed = rs.getTimestamp("closed_at");
                return new Indent(id, rs.getString("number"), loc, rs.getString("loc"), supply, rs.getString("supply"), Status.valueOf(rs.getString("status")),
                    rs.getBoolean("auto"), rs.getTimestamp("created_at").toInstant(), rs.getString("created_name"), closed == null ? null : closed.toInstant(),
                    rs.getString("closed_name"), rs.getString("close_note"), lines(id, loc, supply));
            }).single();
    }

    private List<Line> lines(UUID indent, UUID loc, UUID supply) {
        return jdbc.sql("""
                SELECT l.*, i.name, i.base_unit FROM ward_indent_line l JOIN stock_item i ON i.id = l.item_id WHERE l.indent_id = ? ORDER BY lower(i.name)""").param(indent)
            .query((rs, n) -> {
                UUID item = rs.getObject("item_id", UUID.class);
                long issued = rs.getLong("issued_units");
                return new Line(rs.getObject("id", UUID.class), item, rs.getString("name"), BaseUnit.valueOf(rs.getString("base_unit")), rs.getLong("requested_units"),
                    rs.wasNull() ? null : issued, rs.getBoolean("auto"), rs.getString("note"), pars.usable(loc, item), pars.usable(supply, item));
            }).list();
    }

    private Par par(ResultSet rs) throws SQLException {
        UUID loc = rs.getObject("location_id", UUID.class), item = rs.getObject("item_id", UUID.class);
        long usable = pars.usable(loc, item), min = rs.getLong("min_units");
        boolean active = rs.getBoolean("active");
        return new Par(loc, rs.getString("loc"), item, rs.getString("item"), BaseUnit.valueOf(rs.getString("base_unit")), rs.getObject("supply_location_id", UUID.class),
            rs.getString("supply"), min, rs.getLong("par_units"), usable, active && usable < min, active, rs.getInt("version"));
    }

    private static String blank(String s) { return s == null || s.isBlank() ? null : s.strip(); }
}
