package in.amracare.tally;

import in.amracare.audit.AuditLog;
import in.amracare.identity.*;
import in.amracare.shared.Ids;
import in.amracare.shared.IstClock;
import in.amracare.shared.UserError;
import in.amracare.tally.TallyDtos.*;
import in.amracare.tally.TallyXml.Entry;
import in.amracare.tally.TallyXml.Ledger;
import in.amracare.tally.TallyXml.Voucher;
import in.amracare.tenancy.TenantScope;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;

/**
 * DEV-082 (handbook 9bf): the branch's bills, credit notes, receipts, refunds, payer settlements and goods receipts of
 * a period as Tally vouchers, with the ledgers they use. A period is what was recorded in it (IST), up to the moment
 * of the export, so the files of an export are the same whenever they are downloaded. No patient names: every patient
 * posts to one Patients ledger and vouchers carry the bill or receipt number.
 */
@Service
public class Tally {
    static final JsonMapper JSON = JsonMapper.builder().build();
    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final Clock clock;

    Tally(JdbcClient jdbc, AuditLog audit, Clock clock) { this.jdbc = jdbc; this.audit = audit; this.clock = clock; }

    record Built(Map<String, Ledger> ledgers, List<Voucher> vouchers, long sales, long receipts, long purchases, List<String> problems, String company) {}

    // ---------------------------------------------------------------- settings

    @Transactional(readOnly = true)
    public Setting setting(CurrentUser user, UUID branch) {
        Access.require(user, Permission.TALLY_EXPORT, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return loadSetting();
    }

    @Transactional
    public Setting saveSetting(CurrentUser user, UUID branch, Setting in) {
        Access.require(user, Permission.TALLY_EXPORT, branch);
        TenantScope.apply(jdbc, user.tenantId());
        var names = new HashSet<String>();
        for (var c : in.ledgers().getClass().getRecordComponents()) {
            try { if (!names.add(((String) c.getAccessor().invoke(in.ledgers())).strip().toLowerCase(Locale.ROOT))) throw new UserError("ledger-twice", "Each ledger needs its own name."); }
            catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        }
        String company = in.company() == null || in.company().isBlank() ? null : in.company().strip();
        String ledgers = JSON.writeValueAsString(in.ledgers());
        Timestamp now = Timestamp.from(clock.instant());
        int n = in.version() == 0
            ? jdbc.sql("INSERT INTO tally_setting (tenant_id, company, ledgers, updated_at, updated_by, updated_name) VALUES (?, ?, ?::jsonb, ?, ?, ?) ON CONFLICT DO NOTHING")
                .params(user.tenantId(), company, ledgers, now, user.userId(), StaffNames.of(user)).update()
            : jdbc.sql("UPDATE tally_setting SET company = ?, ledgers = ?::jsonb, version = version + 1, updated_at = ?, updated_by = ?, updated_name = ? WHERE version = ?")
                .params(company, ledgers, now, user.userId(), StaffNames.of(user), in.version()).update();
        if (n == 0) throw new UserError("setting-changed", "Someone else changed the Tally settings. Reload and try again.");
        audit.record("tally.setting_saved", "tenant", user.tenantId(), branch, Map.of());
        return loadSetting();
    }

    private Setting loadSetting() {
        record S(String company, String ledgers, int version) {}
        var s = jdbc.sql("SELECT company, ledgers::text, version FROM tally_setting").query((rs, n) -> new S(rs.getString(1), rs.getString(2), rs.getInt(3))).optional();
        if (s.isEmpty()) return new Setting(null, Ledgers.DEFAULT, 0);
        return new Setting(s.get().company(), JSON.readValue(s.get().ledgers(), Ledgers.class), s.get().version());
    }

    // ---------------------------------------------------------------- preview, export, files

    @Transactional(readOnly = true)
    public Preview preview(CurrentUser user, UUID branch, LocalDate from, LocalDate to) {
        Access.require(user, Permission.TALLY_EXPORT, branch);
        TenantScope.apply(jdbc, user.tenantId());
        period(from, to);
        var b = build(branch, from, to, clock.instant());
        return new Preview(from, to, counts(b), b.ledgers().size(), b.problems(), overlapping(branch, from, to));
    }

    @Transactional
    public Export export(CurrentUser user, UUID branch, NewExport in) {
        Access.require(user, Permission.TALLY_EXPORT, branch);
        TenantScope.apply(jdbc, user.tenantId());
        period(in.from(), in.to());
        if (!Boolean.TRUE.equals(in.again()) && !overlapping(branch, in.from(), in.to()).isEmpty())
            throw new UserError("tally-overlap", "Part of this period was exported before. Importing it again into Tally would enter those vouchers twice.");
        Instant now = clock.instant();
        var b = build(branch, in.from(), in.to(), now);
        if (!b.problems().isEmpty()) throw new UserError("tally-problems", "The export has problems: " + String.join("; ", b.problems()));
        if (b.vouchers().isEmpty()) throw new UserError("tally-empty", "Nothing was billed, paid or received in this period.");
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO tally_export (id, tenant_id, facility_id, from_date, to_date, vouchers, ledgers, sales_paise, receipts_paise, purchases_paise, created_at, created_by, created_name)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
            .params(id, user.tenantId(), branch, in.from(), in.to(), b.vouchers().size(), b.ledgers().size(), b.sales(), b.receipts(), b.purchases(),
                Timestamp.from(now), user.userId(), StaffNames.of(user)).update();
        audit.record("tally.exported", "tally_export", id, branch, Map.of("from", in.from().toString(), "to", in.to().toString(), "vouchers", b.vouchers().size()));
        return exports(branch, id).getFirst();
    }

    @Transactional(readOnly = true)
    public List<Export> list(CurrentUser user, UUID branch) {
        Access.require(user, Permission.TALLY_EXPORT, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return exports(branch, null);
    }

    /** One file of an export: "masters" (the ledgers; import first) or "vouchers". */
    @Transactional
    public String file(CurrentUser user, UUID branch, UUID id, String part) {
        Access.require(user, Permission.TALLY_EXPORT, branch);
        TenantScope.apply(jdbc, user.tenantId());
        record E(LocalDate from, LocalDate to, Instant at) {}
        var e = jdbc.sql("SELECT from_date, to_date, created_at FROM tally_export WHERE id = ? AND facility_id = ?").params(id, branch)
            .query((rs, n) -> new E(rs.getObject(1, LocalDate.class), rs.getObject(2, LocalDate.class), rs.getTimestamp(3).toInstant())).optional()
            .orElseThrow(() -> new UserError("tally-export-not-found", "That export is not at this branch."));
        var b = build(branch, e.from(), e.to(), e.at());
        audit.record("tally.downloaded", "tally_export", id, branch, Map.of("part", part));
        return part.equals("masters") ? TallyXml.masters(b.company(), b.ledgers().values()) : TallyXml.vouchers(b.company(), b.vouchers());
    }

    private void period(LocalDate from, LocalDate to) {
        if (to.isBefore(from)) throw new UserError("bad-period", "The end is before the start.");
        if (to.isAfter(new IstClock(clock).today())) throw new UserError("bad-period", "The period cannot end in the future.");
        if (from.plusDays(92).isBefore(to)) throw new UserError("bad-period", "Export at most three months at a time.");
    }

    private List<Export> overlapping(UUID branch, LocalDate from, LocalDate to) {
        return exports(branch, null).stream().filter(x -> !x.to().isBefore(from) && !x.from().isAfter(to)).toList();
    }

    private List<Export> exports(UUID branch, UUID only) {
        return jdbc.sql("""
                SELECT id, from_date, to_date, vouchers, ledgers, sales_paise, receipts_paise, purchases_paise, created_name, created_at FROM tally_export
                 WHERE facility_id = ? AND (?::uuid IS NULL OR id = ?) ORDER BY from_date DESC, created_at DESC LIMIT 60""").params(branch, only, only)
            .query((rs, n) -> new Export(rs.getObject(1, UUID.class), rs.getObject(2, LocalDate.class), rs.getObject(3, LocalDate.class), rs.getInt(4), rs.getInt(5),
                TallyXml.rupees(rs.getLong(6)), TallyXml.rupees(rs.getLong(7)), TallyXml.rupees(rs.getLong(8)), rs.getString(9), rs.getTimestamp(10).toInstant())).list();
    }

    private static List<Count> counts(Built b) {
        Map<String, long[]> m = new LinkedHashMap<>();
        for (String t : List.of("Sales", "Credit Note", "Receipt", "Payment", "Purchase")) m.put(t, new long[2]);
        for (var v : b.vouchers()) { var c = m.get(v.type()); c[0]++; c[1] += v.debit(); }
        return m.entrySet().stream().map(e -> new Count(e.getKey(), (int) e.getValue()[0], TallyXml.rupees(e.getValue()[1]))).toList();
    }

    // ---------------------------------------------------------------- the vouchers (tenant applied)

    Built build(UUID branch, LocalDate from, LocalDate to, Instant cutoff) {
        var setting = loadSetting();
        var L = setting.ledgers();
        Timestamp start = Timestamp.from(from.atStartOfDay(IstClock.IST).toInstant());
        Timestamp end = Timestamp.from(min(to.plusDays(1).atStartOfDay(IstClock.IST).toInstant(), cutoff.plusNanos(1000)));   // up to and including the moment of the export
        Map<String, Ledger> ledgers = new LinkedHashMap<>();
        List<Voucher> out = new ArrayList<>();
        List<String> problems = new ArrayList<>();
        var use = new Object() {
            String plain(String name, String parent) { ledgers.putIfAbsent(name.toLowerCase(Locale.ROOT), Ledger.of(name, parent)); return name; }
            String gst(String base, String head, BigDecimal rate) {
                String name = base + " " + TallyXml.pct(rate);
                ledgers.putIfAbsent(name.toLowerCase(Locale.ROOT), new Ledger(name, "Duties & Taxes", head, rate, null));
                return name;
            }
        };
        String patients = use.plain(L.patients(), "Sundry Debtors");
        long sales = 0, receipts = 0, purchases = 0;

        // sales: each bill finalised in the period (a later cancellation is its own credit note)
        record Bill(UUID id, String number, Instant at, long payable, long roundOff) {}
        var bills = jdbc.sql("""
                SELECT id, number, finalised_at, payable_paise, round_off_paise FROM bill
                 WHERE facility_id = ? AND number IS NOT NULL AND finalised_at >= ? AND finalised_at < ? ORDER BY finalised_at, number""").params(branch, start, end)
            .query((rs, n) -> new Bill(rs.getObject(1, UUID.class), rs.getString(2), rs.getTimestamp(3).toInstant(), rs.getLong(4), rs.getLong(5))).list();
        for (var b : bills) {
            List<Entry> e = new ArrayList<>();
            e.add(new Entry(patients, b.payable()));
            Map<String, Long> income = new LinkedHashMap<>();
            Map<BigDecimal, long[]> tax = new TreeMap<>();
            jdbc.sql("""
                    SELECT l.source, ci.kind, l.tax_rate, sum(l.taxable_paise), sum(l.cgst_paise), sum(l.sgst_paise) FROM bill_line l
                      LEFT JOIN charge_item ci ON ci.id = l.charge_item_id WHERE l.bill_id = ? AND NOT l.removed GROUP BY 1, 2, 3 ORDER BY 1, 2, 3""").param(b.id())
                .query((rs, n) -> {
                    String ledger = switch (rs.getString(1)) {
                        case "DISPENSE" -> L.pharmacy();
                        case "IPD" -> L.inpatient();
                        default -> switch (rs.getString(2)) {
                            case "CONSULTATION" -> L.consultation(); case "PROCEDURE" -> L.procedure(); case "LAB" -> L.lab(); case "ROOM" -> L.room(); default -> L.other();
                        };
                    };
                    income.merge(ledger, rs.getLong(4), Long::sum);
                    var t = tax.computeIfAbsent(rs.getBigDecimal(3), k -> new long[2]);
                    t[0] += rs.getLong(5); t[1] += rs.getLong(6);
                    return 0;
                }).list();
            income.forEach((ledger, paise) -> { if (paise != 0) e.add(new Entry(use.plain(ledger, "Sales Accounts"), -paise)); });
            gstEntries(e, tax, L.outputCgst(), L.outputSgst(), -1, use::gst);
            if (b.roundOff() != 0) e.add(new Entry(use.plain(L.roundOff(), "Indirect Expenses"), -b.roundOff()));
            out.add(new Voucher(b.id().toString(), "Sales", ist(b.at()), b.number(), null, "AmraCare bill " + b.number(), patients, e));
            sales += b.payable();
        }

        // credit notes on bills (discounts and cancellations), with their GST by rate
        record Cn(UUID id, String number, String kind, Instant at, long amount, long roundOff, String bill) {}
        var cns = jdbc.sql("""
                SELECT c.id, c.number, c.kind, c.decided_at, c.amount_paise, c.round_off_paise, b.number FROM bill_credit_note c JOIN bill b ON b.id = c.bill_id
                 WHERE c.facility_id = ? AND c.status = 'APPROVED' AND c.decided_at >= ? AND c.decided_at < ? ORDER BY c.decided_at, c.number""").params(branch, start, end)
            .query((rs, n) -> new Cn(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getTimestamp(4).toInstant(), rs.getLong(5), rs.getLong(6), rs.getString(7))).list();
        for (var c : cns) {
            List<Entry> e = new ArrayList<>();
            e.add(new Entry(patients, -c.amount()));
            Map<BigDecimal, long[]> tax = new TreeMap<>();
            long taxable = 0, lines = 0;
            for (var r : jdbc.sql("SELECT gst_rate, taxable_paise, cgst_paise, sgst_paise, amount_paise FROM bill_credit_note_rate WHERE credit_note_id = ? ORDER BY gst_rate").param(c.id())
                    .query((rs, n) -> new Object[] {rs.getBigDecimal(1), rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getLong(5)}).list()) {
                taxable += (long) r[1]; lines += (long) r[4];
                var t = tax.computeIfAbsent((BigDecimal) r[0], k -> new long[2]);
                t[0] += (long) r[2]; t[1] += (long) r[3];
            }
            if (taxable != 0) e.add(new Entry(use.plain(L.discounts(), "Sales Accounts"), taxable));
            gstEntries(e, tax, L.outputCgst(), L.outputSgst(), 1, use::gst);
            long rest = c.amount() - lines;   // the round-off given back
            if (rest != 0) e.add(new Entry(use.plain(L.roundOff(), "Indirect Expenses"), rest));
            if (Math.abs(rest) > 50) problems.add("credit note " + c.number() + " has ₹" + TallyXml.rupees(rest) + " without GST rates");
            out.add(new Voucher(c.id().toString(), "Credit Note", ist(c.at()), c.number(), c.bill(),
                (c.kind().equals("CANCEL") ? "Bill " + c.bill() + " cancelled" : "Discount on bill " + c.bill()) + " (AmraCare " + c.number() + ")", patients, e));
        }

        // pharmacy returns: credit notes on medicines given, GST at the item's rate
        record Ret(UUID id, String number, Instant at, long credit, String dsp) {}
        var rets = jdbc.sql("""
                SELECT r.id, r.number, r.returned_at, r.credit_paise, d.number FROM dispense_return r JOIN dispensation d ON d.id = r.dispensation_id
                 WHERE r.facility_id = ? AND r.credit_paise > 0 AND r.returned_at >= ? AND r.returned_at < ? ORDER BY r.returned_at, r.number""").params(branch, start, end)
            .query((rs, n) -> new Ret(rs.getObject(1, UUID.class), rs.getString(2), rs.getTimestamp(3).toInstant(), rs.getLong(4), rs.getString(5))).list();
        for (var r : rets) {
            List<Entry> e = new ArrayList<>();
            e.add(new Entry(patients, -r.credit()));
            Map<BigDecimal, long[]> tax = new TreeMap<>();
            long taxable = 0;
            for (var x : jdbc.sql("SELECT i.gst_rate, sum(l.credit_paise) FROM dispense_return_line l JOIN stock_item i ON i.id = l.item_id WHERE l.return_id = ? GROUP BY 1 ORDER BY 1")
                    .param(r.id()).query((rs, n) -> new Object[] {rs.getBigDecimal(1), rs.getLong(2)}).list()) {
                long[] s = TallyXml.split((long) x[1], (BigDecimal) x[0]);
                taxable += s[0];
                var t = tax.computeIfAbsent((BigDecimal) x[0], k -> new long[2]);
                t[0] += s[1]; t[1] += s[2];
            }
            if (taxable != 0) e.add(new Entry(use.plain(L.pharmacyReturns(), "Sales Accounts"), taxable));
            gstEntries(e, tax, L.outputCgst(), L.outputSgst(), 1, use::gst);
            out.add(new Voucher(r.id().toString(), "Credit Note", ist(r.at()), r.number(), r.dsp(), "Medicines returned on " + r.dsp() + " (AmraCare " + r.number() + ")", patients, e));
        }

        // receipts: money taken (a credit note used to pay is not money and is already in its credit note)
        record Pay(UUID id, String number, String method, long amount, Instant at, String bill) {}
        var pays = jdbc.sql("""
                SELECT p.id, p.number, p.method, p.amount_paise, p.paid_at, b.number FROM payment p LEFT JOIN bill b ON b.id = p.bill_id
                 WHERE p.facility_id = ? AND p.status = 'PAID' AND p.method <> 'CREDIT_NOTE' AND p.paid_at >= ? AND p.paid_at < ? ORDER BY p.paid_at, p.number""")
            .params(branch, start, end)
            .query((rs, n) -> new Pay(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getLong(4), rs.getTimestamp(5).toInstant(), rs.getString(6))).list();
        for (var p : pays) {
            String money = switch (p.method()) {
                case "CASH" -> use.plain(L.cash(), "Cash-in-Hand");
                case "CARD" -> use.plain(L.card(), "Bank Accounts");
                default -> use.plain(L.upi(), "Bank Accounts");
            };
            out.add(new Voucher(p.id().toString(), "Receipt", ist(p.at()), p.number(), p.bill(),
                "AmraCare receipt " + p.number() + (p.bill() == null ? " (advance)" : " on bill " + p.bill()) + " · " + p.method(), patients,
                List.of(new Entry(money, p.amount()), new Entry(patients, -p.amount()))));
            receipts += p.amount();
        }

        // payer settlements: the money in the bank, and TDS the payer deducted
        record Set_(UUID id, int seq, LocalDate on, long amount, long tds, String claimNumber, String reference, String bill) {}
        var sets = jdbc.sql("""
                SELECT e.id, e.seq, e.occurred_on, e.amount_paise, coalesce((SELECT sum(d.amount_paise) FROM claim_deduction d WHERE d.event_id = e.id AND d.reason = 'TDS'), 0),
                       (SELECT max(x.claim_number) FROM claim_event x WHERE x.claim_id = c.id), e.reference, b.number
                  FROM claim_event e JOIN claim c ON c.id = e.claim_id JOIN bill b ON b.id = c.bill_id
                 WHERE c.facility_id = ? AND e.kind = 'SETTLED' AND e.recorded_at >= ? AND e.recorded_at < ? ORDER BY e.recorded_at""").params(branch, start, end)
            .query((rs, n) -> new Set_(rs.getObject(1, UUID.class), rs.getInt(2), rs.getObject(3, LocalDate.class), rs.getLong(4), rs.getLong(5), rs.getString(6),
                rs.getString(7), rs.getString(8))).list();
        for (var s : sets) {
            List<Entry> e = new ArrayList<>();
            if (s.amount() > 0) e.add(new Entry(use.plain(L.bank(), "Bank Accounts"), s.amount()));
            if (s.tds() > 0) e.add(new Entry(use.plain(L.tdsReceivable(), "Current Assets"), s.tds()));
            e.add(new Entry(patients, -(s.amount() + s.tds())));
            out.add(new Voucher(s.id().toString(), "Receipt", s.on(), s.bill() + "/S" + s.seq(), s.reference(),
                "Payer settlement of bill " + s.bill() + (s.claimNumber() == null ? "" : ", claim " + s.claimNumber()), patients, e));
            receipts += s.amount();
        }

        // refunds paid out
        record Ref(UUID id, String number, String method, long amount, Instant at) {}
        var refs = jdbc.sql("SELECT id, number, method, amount_paise, created_at FROM refund WHERE facility_id = ? AND created_at >= ? AND created_at < ? ORDER BY created_at, number")
            .params(branch, start, end)
            .query((rs, n) -> new Ref(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getLong(4), rs.getTimestamp(5).toInstant())).list();
        for (var r : refs) {
            String money = r.method().equals("CASH") ? use.plain(L.cash(), "Cash-in-Hand") : use.plain(L.bank(), "Bank Accounts");
            out.add(new Voucher(r.id().toString(), "Payment", ist(r.at()), r.number(), null, "AmraCare refund " + r.number(), patients,
                List.of(new Entry(patients, r.amount()), new Entry(money, -r.amount()))));
        }

        // purchases: goods received in the period, dated by the supplier's invoice
        String state = jdbc.sql("SELECT substr(gstin, 1, 2) FROM facility WHERE id = ?").param(branch).query(String.class).optional().orElse(null);
        record Grn(UUID id, String number, String invoice, LocalDate invoiceDate, long total, UUID supplier, String supplierName, String gstin) {}
        var grns = jdbc.sql("""
                SELECT g.id, g.number, g.invoice_no, g.invoice_date, g.total_paise, s.id, s.name, s.gstin FROM grn g JOIN supplier s ON s.id = g.supplier_id
                 WHERE g.facility_id = ? AND g.received_at >= ? AND g.received_at < ? ORDER BY g.received_at, g.number""").params(branch, start, end)
            .query((rs, n) -> new Grn(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getObject(4, LocalDate.class), rs.getLong(5),
                rs.getObject(6, UUID.class), rs.getString(7), rs.getString(8))).list();
        Map<UUID, String> supplierLedger = new HashMap<>();
        for (var g : grns) {
            String supplier = supplierLedger.computeIfAbsent(g.supplier(), k -> {
                String name = g.supplierName().strip();
                if (ledgers.containsKey(name.toLowerCase(Locale.ROOT))) name = name + (g.gstin() == null ? " (supplier)" : " " + g.gstin());
                ledgers.put(name.toLowerCase(Locale.ROOT), new Ledger(name, "Sundry Creditors", null, null, g.gstin()));
                return name;
            });
            boolean inter = state != null && g.gstin() != null && !g.gstin().startsWith(state);
            List<Entry> e = new ArrayList<>();
            e.add(new Entry(supplier, -g.total()));
            long lines = 0;
            for (var x : jdbc.sql("SELECT gst_rate, sum(amount_paise) FROM grn_line WHERE grn_id = ? GROUP BY 1 ORDER BY 1").param(g.id())
                    .query((rs, n) -> new Object[] {rs.getBigDecimal(1), rs.getLong(2)}).list()) {
                BigDecimal rate = (BigDecimal) x[0];
                long amount = (long) x[1];
                lines += amount;
                long[] s = TallyXml.split(amount, rate);
                String purchase = L.purchases() + " " + TallyXml.pct(rate);
                ledgers.putIfAbsent(purchase.toLowerCase(Locale.ROOT), Ledger.of(purchase, "Purchase Accounts"));
                e.add(new Entry(purchase, s[0]));
                if (s[1] + s[2] > 0) {
                    if (inter) e.add(new Entry(use.gst(L.inputIgst(), "Integrated Tax", rate), s[1] + s[2]));
                    else {
                        BigDecimal half = rate.divide(BigDecimal.valueOf(2));
                        e.add(new Entry(use.gst(L.inputCgst(), "Central Tax", half), s[1]));
                        e.add(new Entry(use.gst(L.inputSgst(), "State Tax", half), s[2]));
                    }
                }
            }
            if (g.total() != lines) e.add(new Entry(use.plain(L.roundOff(), "Indirect Expenses"), g.total() - lines));
            if (Math.abs(g.total() - lines) > 100) problems.add("goods receipt " + g.number() + ": the invoice total differs from its lines by ₹" + TallyXml.rupees(g.total() - lines));
            out.add(new Voucher(g.id().toString(), "Purchase", g.invoiceDate(), g.number(), g.invoice(), "AmraCare " + g.number() + ", invoice " + g.invoice(), supplier, e));
            purchases += g.total();
        }

        problems.addAll(0, TallyXml.check(ledgers.values(), out));
        return new Built(ledgers, out, sales, receipts, purchases, problems, setting.company());
    }

    interface GstLedger { String of(String base, String head, BigDecimal rate); }

    /** CGST and SGST at half the rate each; sign 1 for debits (credit notes), -1 for credits (sales). */
    private static void gstEntries(List<Entry> e, Map<BigDecimal, long[]> tax, String cgst, String sgst, int sign, GstLedger use) {
        for (var t : tax.entrySet()) {
            if (t.getKey().signum() == 0) continue;
            BigDecimal half = t.getKey().divide(BigDecimal.valueOf(2));
            if (t.getValue()[0] != 0) e.add(new Entry(use.of(cgst, "Central Tax", half), sign * t.getValue()[0]));
            if (t.getValue()[1] != 0) e.add(new Entry(use.of(sgst, "State Tax", half), sign * t.getValue()[1]));
        }
    }

    private static LocalDate ist(Instant i) { return LocalDate.ofInstant(i, IstClock.IST); }
    private static Instant min(Instant a, Instant b) { return a.isBefore(b) ? a : b; }
}
