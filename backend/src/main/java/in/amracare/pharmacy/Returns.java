package in.amracare.pharmacy;

import in.amracare.audit.AuditLog;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.identity.StaffNames;
import in.amracare.numbering.NumberSeries;
import in.amracare.pharmacy.ReturnCountDtos.*;
import in.amracare.pharmacy.StockDtos.BaseUnit;
import in.amracare.shared.Ids;
import in.amracare.shared.IstClock;
import in.amracare.shared.Money;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.HtmlUtils;

import java.sql.Timestamp;
import java.time.*;
import java.util.*;

/**
 * DEV-038 returns of dispensed medicines (EC-28, handbook 9u): within the hospital's return window (days after the
 * dispensing date, India time), sealed packs only (whole multiples of the smallest pack), never more than was given,
 * back into the original batch (not when it has expired or was recalled), with a credit note for the part of the line's
 * price, rounded down so it is never more than was charged.
 */
@Service
public class Returns {
    static final int DEFAULT_WINDOW = 7;
    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final Clock clock;
    private final NumberSeries numbers;
    private final StockLedger ledger;

    Returns(JdbcClient jdbc, AuditLog audit, Clock clock, NumberSeries numbers, StockLedger ledger) {
        this.jdbc = jdbc; this.audit = audit; this.clock = clock; this.numbers = numbers; this.ledger = ledger;
    }

    @Transactional
    public PharmacySetting setting(CurrentUser user, UUID branch) {
        if (!Access.can(user, Permission.DISPENSE, branch)) Access.require(user, Permission.SETTINGS_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return new PharmacySetting(window(user.tenantId()), expiryAlertDays(user.tenantId()));
    }

    @Transactional
    public PharmacySetting setSetting(CurrentUser user, UUID branch, PharmacySetting in) {
        Access.require(user, Permission.SETTINGS_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        int expiry = in.expiryAlertDays() != null ? in.expiryAlertDays() : expiryAlertDays(user.tenantId());
        jdbc.sql("""
            INSERT INTO pharmacy_setting (tenant_id, return_window_days, expiry_alert_days, updated_at, updated_by) VALUES (?, ?, ?, ?, ?)
            ON CONFLICT (tenant_id) DO UPDATE SET return_window_days = EXCLUDED.return_window_days, expiry_alert_days = EXCLUDED.expiry_alert_days,
                updated_at = EXCLUDED.updated_at, updated_by = EXCLUDED.updated_by""")
            .params(user.tenantId(), in.returnWindowDays(), expiry, now(), user.userId()).update();
        audit.record("pharmacy.setting_changed", "tenant", user.tenantId(), branch, Map.of("returnWindowDays", in.returnWindowDays(), "expiryAlertDays", expiry));
        return new PharmacySetting(in.returnWindowDays(), expiry);
    }

    private int window(UUID tenant) {
        return jdbc.sql("SELECT return_window_days FROM pharmacy_setting WHERE tenant_id = ?").param(tenant).query(Integer.class).optional().orElse(DEFAULT_WINDOW);
    }

    /** DEV-039: how many days ahead a batch counts as expiring (90 unless set). */
    int expiryAlertDays(UUID tenant) {
        return jdbc.sql("SELECT expiry_alert_days FROM pharmacy_setting WHERE tenant_id = ?").param(tenant).query(Integer.class).optional().orElse(90);
    }

    private record Disp(UUID id, String number, UUID facility, UUID location, Instant at, String patient) {}

    private Disp disp(UUID id, UUID branch) {
        return jdbc.sql("SELECT id, number, facility_id, location_id, dispensed_at, patient_name FROM dispensation WHERE id = ?").param(id)
            .query((rs, n) -> new Disp(rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, UUID.class), rs.getObject(4, UUID.class),
                rs.getTimestamp(5).toInstant(), rs.getString(6))).optional()
            .filter(d -> d.facility().equals(branch))
            .orElseThrow(() -> new UserError("dispensation-not-found", "That dispensing was not found at this branch."));
    }

    /** What may be given back for one dispensing, by its id or its number. */
    @Transactional
    public Returnable returnable(CurrentUser user, UUID branch, String idOrNumber) {
        Access.require(user, Permission.DISPENSE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        UUID id;
        try { id = UUID.fromString(idOrNumber); }
        catch (IllegalArgumentException e) {
            id = jdbc.sql("SELECT id FROM dispensation WHERE upper(number) = upper(?)").param(idOrNumber.strip()).query(UUID.class).optional()
                .orElseThrow(() -> new UserError("dispensation-not-found", "No dispensing has that number."));
        }
        Disp d = disp(id, branch);
        LocalDate last = LocalDate.ofInstant(d.at(), IstClock.IST).plusDays(window(user.tenantId()));
        var lines = jdbc.sql("""
                SELECT l.id, l.item_id, l.item_name, l.batch_id, b.batch_no, b.expiry_date, i.base_unit, l.qty_units, l.price_paise,
                       (SELECT coalesce(sum(r.qty_units), 0) FROM dispense_return_line r WHERE r.dispensation_line_id = l.id) AS returned,
                       EXISTS (SELECT 1 FROM stock_batch_recall rc WHERE rc.batch_id = l.batch_id) AS recalled
                  FROM dispensation_line l JOIN stock_batch b ON b.id = l.batch_id JOIN stock_item i ON i.id = l.item_id
                 WHERE l.dispensation_id = ? ORDER BY l.line_no""").param(id)
            .query((rs, n) -> {
                UUID item = rs.getObject("item_id", UUID.class);
                var sealed = sealedPack(item);
                LocalDate exp = rs.getObject("expiry_date", LocalDate.class);
                return new ReturnableLine(rs.getObject("id", UUID.class), item, rs.getString("item_name"), rs.getObject("batch_id", UUID.class),
                    rs.getString("batch_no"), YearMonth.from(exp).toString(), BaseUnit.valueOf(rs.getString("base_unit")), rs.getLong("qty_units"),
                    rs.getLong("returned"), StockItems.rupees(new Money(rs.getLong("price_paise"))), sealed.units(), sealed.name(),
                    !exp.isBefore(today()) && !rs.getBoolean("recalled"));
            }).list();
        return new Returnable(id, d.number(), d.at(), d.patient(), last, !today().isAfter(last), lines);
    }

    /** The smallest pack bigger than one unit (a strip), or the base unit when the item has none (a bottle). */
    private StockItems.PackRow sealedPack(UUID itemId) {
        return jdbc.sql("SELECT id, name, units FROM stock_pack WHERE item_id = ? AND active ORDER BY (units = 1), units LIMIT 1").param(itemId)
            .query((rs, n) -> new StockItems.PackRow(rs.getObject(1, UUID.class), rs.getString(2), rs.getInt(3))).single();
    }

    @Transactional
    public CreditNote giveBack(CurrentUser user, UUID branch, ReturnInput in) {
        Access.require(user, Permission.DISPENSE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        UUID tenant = user.tenantId();
        // two returns of one dispensing take turns, so together they never return more than was given
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(?, 1))").param(in.dispensationId().toString()).query((rs, n) -> 1).list();
        Returnable r = returnable(user, branch, in.dispensationId().toString());
        if (!r.withinWindow()) throw new UserError("return-window-passed", "Returns for " + r.number() + " were accepted until " + r.lastReturnDay() + ".");
        StockLedger.Loc loc = ledger.location(in.locationId() != null ? in.locationId()
            : jdbc.sql("SELECT location_id FROM dispensation WHERE id = ?").param(in.dispensationId()).query(UUID.class).single(), branch);
        if (loc.quarantine()) throw new UserError("location-quarantine", "Returned packs do not go into quarantine.");
        Map<UUID, ReturnableLine> byId = new HashMap<>();
        r.lines().forEach(l -> byId.put(l.dispensationLineId(), l));
        Map<UUID, Long> asked = new HashMap<>();
        for (ReturnLineInput l : in.lines()) asked.merge(l.dispensationLineId(), l.qty(), Long::sum);
        UUID id = Ids.newId(), group = Ids.newId();
        String by = user.userId(), byName = StaffNames.of(user), reason = in.reason().strip();
        record Out(ReturnableLine line, long qty, long credit) {}
        List<Out> outs = new ArrayList<>();
        for (var e : asked.entrySet()) {
            ReturnableLine l = byId.get(e.getKey());
            if (l == null) throw new UserError("return-line-not-found", "A line is not part of " + r.number() + ".");
            long qty = e.getValue();
            if (qty > l.qty() - l.returned()) throw new UserError("return-too-many", "Only " + (l.qty() - l.returned()) + " of " + l.itemName() + " can be returned.");
            if (qty % l.sealedPackUnits() != 0)
                throw new UserError("not-sealed", "Only sealed packs come back: " + l.itemName() + " in whole " + l.sealedPackName() + "s of " + l.sealedPackUnits() + ".");
            if (!l.restockable()) throw new UserError("return-batch-unusable", "Batch " + l.batchNo() + " has expired or was recalled; it cannot go back into stock.");
            long price = Money.parse(l.price()).paise();
            long credit = Math.multiplyExact(price, qty) / l.qty();   // rounded down: never more than was charged
            outs.add(new Out(l, qty, credit));
        }
        long total = outs.stream().mapToLong(Out::credit).sum();
        numbers.ensure(tenant, branch, "credit-note", "CN");
        String number = numbers.next(tenant, branch, "credit-note", today()).toString();
        jdbc.sql("""
            INSERT INTO dispense_return (id, tenant_id, facility_id, number, dispensation_id, location_id, credit_paise, reason, group_id, returned_at, returned_by, returned_name)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
            .params(id, tenant, branch, number, in.dispensationId(), loc.id(), total, reason, group, now(), by, byName).update();
        for (Out o : outs) {
            jdbc.sql("INSERT INTO dispense_return_line (id, tenant_id, return_id, dispensation_line_id, item_id, batch_id, qty_units, credit_paise) VALUES (?, ?, ?, ?, ?, ?, ?, ?)")
                .params(Ids.newId(), tenant, id, o.line().dispensationLineId(), o.line().itemId(), o.line().batchId(), o.qty(), o.credit()).update();
            ledger.returnInternal(tenant, loc, ledger.batch(o.line().batchId()), o.qty(), "Returned: " + reason, id, group, by, byName);
        }
        audit.record("pharmacy.returned", "dispense_return", id, branch, Map.of("number", number, "dispensation", r.number(),
            "credit", StockItems.rupees(new Money(total)), "reason", reason));
        return note(id);
    }

    @Transactional
    public List<CreditNote> returns(CurrentUser user, UUID branch, UUID dispensationId) {
        Access.require(user, Permission.DISPENSE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return jdbc.sql("SELECT id FROM dispense_return WHERE facility_id = ? AND (?::uuid IS NULL OR dispensation_id = ?) ORDER BY returned_at DESC LIMIT 50")
            .params(branch, dispensationId, dispensationId).query(UUID.class).list().stream().map(this::note).toList();
    }

    /** The credit note as a page to print, every value escaped. */
    @Transactional
    public String creditNotePage(CurrentUser user, UUID branch, UUID id) {
        Access.require(user, Permission.DISPENSE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        UUID f = jdbc.sql("SELECT facility_id FROM dispense_return WHERE id = ?").param(id).query(UUID.class).optional()
            .orElseThrow(() -> new UserError("return-not-found", "That credit note was not found."));
        if (!f.equals(branch)) throw new UserError("return-not-found", "That credit note was not found at this branch.");
        CreditNote c = note(id);
        String branchName = jdbc.sql("SELECT name FROM facility WHERE id = ?").param(branch).query(String.class).optional().orElse("");
        StringBuilder h = new StringBuilder("""
            <!DOCTYPE html><html lang="en"><head><meta charset="utf-8"><title>Credit note %s</title><style>
            @page { size: A5; margin: 10mm; } body { font-family: 'Noto Sans', Arial, sans-serif; font-size: 10pt; }
            table { border-collapse: collapse; width: 100%%; } th, td { border-bottom: 1px solid #999; padding: 3px; text-align: left; } td.r, th.r { text-align: right; }
            h1 { font-size: 14pt; margin: 0; }
            </style></head><body><h1>Credit note %s</h1><p>%s · %s<br>Against %s%s<br>Reason: %s</p>
            <table><thead><tr><th>Item</th><th>Batch</th><th class="r">Qty</th><th class="r">Credit ₹</th></tr></thead><tbody>
            """.formatted(esc(c.number()), esc(c.number()), esc(branchName), LocalDate.ofInstant(c.returnedAt(), IstClock.IST), esc(c.dispensationNumber()),
                c.patientName() == null ? "" : " · " + esc(c.patientName()), esc(c.reason())));
        for (ReturnedLine l : c.lines())
            h.append("<tr><td>").append(esc(l.itemName())).append("</td><td>").append(esc(l.batchNo())).append("</td><td class=\"r\">").append(l.qty())
                .append("</td><td class=\"r\">").append(l.credit()).append("</td></tr>\n");
        return h.append("</tbody></table><p><b>Total credit ₹").append(c.credit()).append("</b> · ").append(esc(c.returnedName())).append("</p></body></html>\n").toString();
    }

    private CreditNote note(UUID id) {
        var lines = jdbc.sql("""
                SELECT i.name, b.batch_no, l.qty_units, l.credit_paise FROM dispense_return_line l JOIN stock_item i ON i.id = l.item_id
                  JOIN stock_batch b ON b.id = l.batch_id WHERE l.return_id = ? ORDER BY i.name, b.batch_no""").param(id)
            .query((rs, n) -> new ReturnedLine(rs.getString(1), rs.getString(2), rs.getLong(3), StockItems.rupees(new Money(rs.getLong(4))))).list();
        return jdbc.sql("""
                SELECT r.*, d.number AS dnum, d.patient_name, l.name AS loc FROM dispense_return r JOIN dispensation d ON d.id = r.dispensation_id
                  JOIN stock_location l ON l.id = r.location_id WHERE r.id = ?""").param(id)
            .query((rs, n) -> new CreditNote(id, rs.getString("number"), rs.getObject("dispensation_id", UUID.class), rs.getString("dnum"), rs.getString("patient_name"),
                rs.getString("loc"), StockItems.rupees(new Money(rs.getLong("credit_paise"))), rs.getString("reason"), rs.getTimestamp("returned_at").toInstant(),
                rs.getString("returned_name"), lines)).single();
    }

    private static String esc(String s) { return HtmlUtils.htmlEscape(s, "UTF-8"); }
    private Timestamp now() { return Timestamp.from(clock.instant()); }
    private LocalDate today() { return new IstClock(clock).today(); }
}
