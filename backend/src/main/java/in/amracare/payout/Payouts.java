package in.amracare.payout;

import in.amracare.audit.AuditLog;
import in.amracare.billing.BillEarnings;
import in.amracare.billing.BillFinalised;
import in.amracare.billing.BillMoneyChanged;
import in.amracare.claims.ClaimTracker;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.identity.StaffNames;
import in.amracare.payout.PayoutDtos.*;
import in.amracare.shared.Ids;
import in.amracare.shared.IstClock;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.*;

/**
 * DEV-075 (handbook 9az, EC-54): doctors' payout rules and payout lines.
 *
 * <p>Payout lines follow the money. Every change of money on a bill ({@link BillMoneyChanged}: an allocation to or from
 * it, a payer's settlement) and every finalised bill runs {@link #sync} in the same transaction: the bill's doctor lines
 * get their basis once (the rule in force on the day the bill was finalised), then each basis is brought to its share
 * of what the bill has received (the patient's money on it plus the payer's settlement, TDS included, at most the
 * bill's payable; nothing once cancelled). The difference is a new line in the current month or, if that is closed,
 * the first open month after it. Closed months are never written to (a trigger refuses it too).
 */
@Service
public class Payouts {
    static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private final JdbcClient jdbc;
    private final BillEarnings bills;
    private final ClaimTracker claims;
    private final AuditLog audit;
    private final Clock clock;
    private final Statements statements;

    Payouts(JdbcClient jdbc, BillEarnings bills, ClaimTracker claims, AuditLog audit, Clock clock, Statements statements) {
        this.jdbc = jdbc; this.bills = bills; this.claims = claims; this.audit = audit; this.clock = clock; this.statements = statements;
    }

    // ---------------------------------------------------------------- following the money

    @EventListener
    void onMoney(BillMoneyChanged e) { sync(e.tenantId(), e.billId()); }

    @EventListener
    void onFinal(BillFinalised e) { sync(e.tenantId(), e.billId()); }

    /** Brings the bill's payout lines to what its money says. Joins the caller's transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void sync(UUID tenant, UUID billId) {
        TenantScope.apply(jdbc, tenant);
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(?, 75))").param("payout:" + billId).query((rs, n) -> 1).single();
        var head = bills.head(billId).orElse(null);
        if (head == null || "DRAFT".equals(head.status())) return;
        boolean cancelled = "CANCELLED".equals(head.status());
        if (!cancelled) ensureBases(tenant, head);
        record Basis(UUID id, UUID doctor, long full, long have) {}
        var bases = jdbc.sql("""
                SELECT b.id, b.doctor_id, b.full_paise, coalesce((SELECT sum(l.amount_paise) FROM payout_line l WHERE l.basis_id = b.id), 0)
                  FROM payout_basis b WHERE b.bill_id = ? ORDER BY b.created_at, b.id""").param(billId)
            .query((rs, n) -> new Basis(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getLong(3), rs.getLong(4))).list();
        if (bases.isEmpty()) return;
        long payable = head.payablePaise();
        long received = cancelled ? 0 : Math.max(0, Math.min(payable, bills.patientPaid(billId) + claims.paidByPayer(billId)));
        LocalDate month = null;
        for (var b : bases) {
            long diff = PayoutMath.earned(b.full(), received, payable) - b.have();
            if (diff == 0) continue;
            if (month == null) {   // shared with other bills; a month being closed waits for us, and we for it
                jdbc.sql("SELECT pg_advisory_xact_lock_shared(hashtextextended(?, 75))").param("payout-month:" + head.facilityId()).query((rs, n) -> 1).single();
                month = PayoutMath.month(new IstClock(clock).today(), closedMonths(head.facilityId()));
            }
            jdbc.sql("""
                    INSERT INTO payout_line (id, tenant_id, facility_id, doctor_id, bill_id, basis_id, month, amount_paise, received_paise, payable_paise, created_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(Ids.newId(), tenant, head.facilityId(), b.doctor(), billId, b.id(), month, diff, received, payable, Timestamp.from(clock.instant())).update();
        }
    }

    private void ensureBases(UUID tenant, BillEarnings.Head head) {
        var lines = bills.doctorLines(head.id());
        if (lines.isEmpty()) return;
        Set<UUID> have = new HashSet<>(jdbc.sql("SELECT bill_line_id FROM payout_basis WHERE bill_id = ?").param(head.id()).query(UUID.class).list());
        if (have.size() == lines.size()) return;
        Set<UUID> visitPaid = new HashSet<>(jdbc.sql("SELECT doctor_id FROM payout_basis WHERE bill_id = ? AND method = 'PER_VISIT' AND full_paise > 0")
            .param(head.id()).query(UUID.class).list());
        LocalDate on = (head.finalisedAt() == null ? clock.instant() : head.finalisedAt()).atZone(IST).toLocalDate();
        List<PayoutMath.Rule> rules = rules();
        for (var l : lines) {
            if (have.contains(l.id())) continue;
            var rule = PayoutMath.ruleFor(rules, l.doctorId(), l.chargeItemId(), l.kind(), on).orElse(null);
            boolean firstVisit = rule != null && rule.method() == PayoutMath.Method.PER_VISIT && !visitPaid.contains(l.doctorId());
            long full = PayoutMath.full(rule, l.qty(), l.taxablePaise(), firstVisit);
            if (firstVisit && full > 0) visitPaid.add(l.doctorId());
            jdbc.sql("""
                    INSERT INTO payout_basis (id, tenant_id, facility_id, bill_id, bill_line_id, doctor_id, rule_id, method, full_paise, created_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(Ids.newId(), tenant, head.facilityId(), head.id(), l.id(), l.doctorId(), rule == null ? null : rule.id(),
                    rule == null ? "NONE" : rule.method().name(), full, Timestamp.from(clock.instant())).update();
        }
    }

    private List<PayoutMath.Rule> rules() {
        return jdbc.sql("SELECT id, doctor_id, charge_item_id, charge_kind, method, percent_bp, amount_paise, effective_from FROM payout_rule")
            .query((rs, n) -> {
                long a = rs.getLong(7);
                Long amount = rs.wasNull() ? null : a;
                int p = rs.getInt(6);
                Integer bp = rs.wasNull() ? null : p;
                return new PayoutMath.Rule(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class), rs.getString(4),
                    PayoutMath.Method.valueOf(rs.getString(5)), bp, amount, rs.getObject(8, LocalDate.class));
            }).list();
    }

    private Set<LocalDate> closedMonths(UUID facility) {
        return new HashSet<>(jdbc.sql("SELECT month FROM payout_month WHERE facility_id = ?").param(facility).query(LocalDate.class).list());
    }

    // ---------------------------------------------------------------- rules (PAYOUT_MANAGE)

    @Transactional(readOnly = true)
    public List<Rule> listRules(CurrentUser user, UUID branch) {
        Access.require(user, Permission.PAYOUT_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        LocalDate today = new IstClock(clock).today();
        var all = jdbc.sql("""
                SELECT r.id, r.doctor_id, d.full_name, r.charge_item_id, c.name, r.charge_kind, r.method, r.percent_bp, r.amount_paise, r.effective_from, r.note,
                       r.created_name, r.created_at
                  FROM payout_rule r LEFT JOIN doctor d ON d.id = r.doctor_id LEFT JOIN charge_item c ON c.id = r.charge_item_id
                 ORDER BY d.full_name NULLS FIRST, c.name NULLS FIRST, r.charge_kind NULLS FIRST, r.effective_from DESC""")
            .query((rs, n) -> {
                long a = rs.getLong(9);
                String amount = rs.wasNull() ? null : rupees(a);
                int p = rs.getInt(8);
                String pct = rs.wasNull() ? null : BigDecimal.valueOf(p, 2).toPlainString();
                String kind = rs.getString(6);
                return new Rule(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getObject(4, UUID.class), rs.getString(5),
                    kind == null ? null : ChargeKind.valueOf(kind), Method.valueOf(rs.getString(7)), pct, amount, rs.getObject(10, LocalDate.class),
                    rs.getString(11), rs.getString(12), rs.getTimestamp(13).toInstant(), false);
            }).list();
        // the current rule of a scope: the latest that has started
        Map<String, UUID> current = new HashMap<>();
        for (var r : all) {
            if (r.effectiveFrom().isAfter(today)) continue;
            String scope = r.doctorId() + "|" + r.chargeItemId() + "|" + r.chargeKind();
            var had = current.get(scope);
            if (had == null) current.put(scope, r.id());   // listed newest first within a scope
        }
        return all.stream().map(r -> new Rule(r.id(), r.doctorId(), r.doctorName(), r.chargeItemId(), r.chargeItemName(), r.chargeKind(), r.method(),
            r.percent(), r.amount(), r.effectiveFrom(), r.note(), r.createdName(), r.createdAt(), current.containsValue(r.id()))).toList();
    }

    @Transactional
    public List<Rule> addRule(CurrentUser user, UUID branch, NewRule in) {
        Access.require(user, Permission.PAYOUT_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        if (in.chargeItemId() != null && in.chargeKind() != null)
            throw new UserError("rule-scope", "A rule is for one charge or one kind of charge, not both.");
        Integer bp = null;
        Long amount = null;
        switch (in.method()) {
            case PERCENT -> {
                if (in.percent() == null) throw new UserError("percent-needed", "Give the doctor's percentage.");
                bp = new BigDecimal(in.percent()).movePointRight(2).intValueExact();
                if (bp <= 0) throw new UserError("percent-needed", "Give the doctor's percentage.");
            }
            case FIXED, PER_VISIT -> {
                if (in.amount() == null) throw new UserError("amount-needed", "Give the amount in rupees.");
                amount = new BigDecimal(in.amount()).movePointRight(2).longValueExact();
                if (amount <= 0) throw new UserError("amount-needed", "Give the amount in rupees.");
            }
            case NONE -> { }
        }
        if (in.doctorId() != null && jdbc.sql("SELECT count(*) FROM doctor WHERE id = ?").param(in.doctorId()).query(Long.class).single() == 0)
            throw new UserError("doctor-not-found", "That doctor was not found.");
        if (in.chargeItemId() != null && jdbc.sql("SELECT count(*) FROM charge_item WHERE id = ?").param(in.chargeItemId()).query(Long.class).single() == 0)
            throw new UserError("charge-not-found", "That charge was not found.");
        // a rule may start today or later; bills already finalised keep the rule they were finalised under
        if (in.effectiveFrom().isBefore(new IstClock(clock).today()))
            throw new UserError("rule-in-past", "A rule starts today or later; finalised bills keep the rule they had.");
        UUID id = Ids.newId();
        try {
            jdbc.sql("""
                    INSERT INTO payout_rule (id, tenant_id, doctor_id, charge_item_id, charge_kind, method, percent_bp, amount_paise, effective_from, note,
                                             created_at, created_by, created_name) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(id, user.tenantId(), in.doctorId(), in.chargeItemId(), in.chargeKind() == null ? null : in.chargeKind().name(), in.method().name(), bp,
                    amount, in.effectiveFrom(), in.note() == null || in.note().isBlank() ? null : in.note().strip(), Timestamp.from(clock.instant()),
                    user.userId(), StaffNames.of(user)).update();
        } catch (DuplicateKeyException e) {
            throw new UserError("rule-exists", "There is already a rule for this doctor and charge starting that day.");
        }
        audit.record("payout.rule_added", "payout_rule", id, branch, Map.of("method", in.method().name(), "from", in.effectiveFrom().toString()));
        return listRules(user, branch);
    }

    // ---------------------------------------------------------------- months (PAYROLL_VIEW; closing PAYROLL_APPROVE)

    @Transactional(readOnly = true)
    public List<MonthSummary> months(CurrentUser user, UUID branch) {
        Access.require(user, Permission.PAYROLL_VIEW, branch);
        TenantScope.apply(jdbc, user.tenantId());
        YearMonth now = YearMonth.from(new IstClock(clock).today());
        Map<LocalDate, MonthSummary> out = new TreeMap<>(Comparator.reverseOrder());
        for (int i = 0; i < 12; i++) {
            LocalDate m = now.minusMonths(i).atDay(1);
            out.put(m, new MonthSummary(YearMonth.from(m).toString(), false, null, null, rupees(total(branch, m))));
        }
        jdbc.sql("SELECT month, closed_at, closed_name, total_paise FROM payout_month WHERE facility_id = ?").param(branch)
            .query(rs -> {
                LocalDate m = rs.getObject(1, LocalDate.class);
                out.put(m, new MonthSummary(YearMonth.from(m).toString(), true, rs.getTimestamp(2).toInstant(), rs.getString(3), rupees(rs.getLong(4))));
            });
        return List.copyOf(out.values());
    }

    @Transactional(readOnly = true)
    public Month month(CurrentUser user, UUID branch, String month) {
        Access.require(user, Permission.PAYROLL_VIEW, branch);
        TenantScope.apply(jdbc, user.tenantId());
        LocalDate m = parse(month);
        var lines = jdbc.sql("""
                SELECT l.id, l.doctor_id, d.full_name, l.bill_id, b.number, bl.description, pb.method, pb.full_paise, l.amount_paise, l.received_paise,
                       l.payable_paise, l.created_at
                  FROM payout_line l JOIN doctor d ON d.id = l.doctor_id JOIN bill b ON b.id = l.bill_id JOIN payout_basis pb ON pb.id = l.basis_id
                  JOIN bill_line bl ON bl.id = pb.bill_line_id
                 WHERE l.facility_id = ? AND l.month = ? ORDER BY d.full_name, l.created_at, l.id""").params(branch, m)
            .query((rs, n) -> new Line(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getObject(4, UUID.class), rs.getString(5),
                rs.getString(6), Method.valueOf(rs.getString(7)), rupees(rs.getLong(8)), rupees(rs.getLong(9)), rupees(rs.getLong(10)), rupees(rs.getLong(11)),
                rs.getTimestamp(12).toInstant())).list();
        Map<UUID, long[]> sums = new LinkedHashMap<>();
        Map<UUID, String> names = new HashMap<>();
        long total = 0;
        for (var l : lines) {
            long a = paise(l.amount());
            long[] s = sums.computeIfAbsent(l.doctorId(), k -> new long[3]);
            names.put(l.doctorId(), l.doctorName());
            s[0]++;
            if (a > 0) s[1] += a; else s[2] -= a;
            total += a;
        }
        List<DoctorTotal> doctors = new ArrayList<>();
        sums.forEach((d, s) -> doctors.add(new DoctorTotal(d, names.get(d), (int) s[0], rupees(s[1]), rupees(s[2]), rupees(s[1] - s[2]))));
        record Closed(java.time.Instant at, String name) {}
        var closed = jdbc.sql("SELECT closed_at, closed_name FROM payout_month WHERE facility_id = ? AND month = ?").params(branch, m)
            .query((rs, n) -> new Closed(rs.getTimestamp(1).toInstant(), rs.getString(2))).optional();
        boolean canClose = closed.isEmpty() && m.isBefore(new IstClock(clock).today().withDayOfMonth(1)) && Access.can(user, Permission.PAYROLL_APPROVE, branch);
        return new Month(YearMonth.from(m).toString(), closed.isPresent(), closed.map(Closed::at).orElse(null), closed.map(Closed::name).orElse(null), canClose,
            rupees(total), doctors, lines);
    }

    /** EC-54: closes a month that is over. Its lines never change; money moving later goes in a later month. */
    @Transactional
    public Month close(CurrentUser user, UUID branch, String month, Close in) {
        Access.require(user, Permission.PAYROLL_APPROVE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        LocalDate m = parse(month);
        if (!m.isBefore(new IstClock(clock).today().withDayOfMonth(1))) throw new UserError("month-not-over", "A month can be closed once it is over.");
        // no new line can slip in between the total and the close: lines of this branch take the same lock
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(?, 75))").param("payout-month:" + branch).query((rs, n) -> 1).single();
        long total = total(branch, m);
        if (total != paise(in.total())) throw new UserError("payout-changed", "The month's payouts changed to ₹" + rupees(total) + ". Look again before closing.");
        try {
            jdbc.sql("INSERT INTO payout_month (tenant_id, facility_id, month, total_paise, closed_at, closed_by, closed_name) VALUES (?, ?, ?, ?, ?, ?, ?)")
                .params(user.tenantId(), branch, m, total, Timestamp.from(clock.instant()), user.userId(), StaffNames.of(user)).update();
        } catch (DuplicateKeyException e) {
            throw new UserError("month-closed", "That month is already closed.");
        }
        audit.record("payout.month_closed", "payout_month", branch, branch, Map.of("month", YearMonth.from(m).toString(), "total", rupees(total)));
        statements.make(user, branch, m);   // DEV-076: each doctor's statement, with TDS, in the same transaction
        return month(user, branch, month);
    }

    private long total(UUID branch, LocalDate m) {
        return jdbc.sql("SELECT coalesce(sum(amount_paise), 0) FROM payout_line WHERE facility_id = ? AND month = ?").params(branch, m).query(Long.class).single();
    }

    static LocalDate parse(String month) {
        try { return YearMonth.parse(month).atDay(1); }
        catch (java.time.DateTimeException e) { throw new UserError("bad-month", "Give the month as YYYY-MM."); }
    }

    static String rupees(long paise) { return BigDecimal.valueOf(paise, 2).toPlainString(); }

    static long paise(String rupees) { return new BigDecimal(rupees).movePointRight(2).longValueExact(); }
}
