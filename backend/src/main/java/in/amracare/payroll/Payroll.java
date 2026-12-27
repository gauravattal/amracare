package in.amracare.payroll;

import in.amracare.audit.AuditLog;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.identity.StaffNames;
import in.amracare.notification.NotificationRequest;
import in.amracare.notification.Notifications;
import in.amracare.payroll.PayrollDtos.*;
import in.amracare.shared.Ids;
import in.amracare.shared.IstClock;
import in.amracare.shared.Lang;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.*;
import java.time.format.TextStyle;
import java.util.*;

/**
 * DEV-079 (handbook 9bd, EC-53): payroll. PAYROLL_VIEW keeps staff payroll details and salaries and prepares a month's
 * run; PAYROLL_APPROVE (owners) approves it, which sends each person their payslip on WhatsApp, or discards it. Staff
 * see their own approved payslips (ROSTER_VIEW). The arithmetic is {@link PayrollMath}.
 */
@Service
public class Payroll {
    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final Clock clock;
    private final Notifications notifications;

    Payroll(JdbcClient jdbc, AuditLog audit, Clock clock, Notifications notifications) {
        this.jdbc = jdbc; this.audit = audit; this.clock = clock; this.notifications = notifications;
    }

    // ---------------------------------------------------------------- settings and staff

    @Transactional(readOnly = true)
    public Setting setting(CurrentUser user, UUID branch) {
        Access.require(user, Permission.PAYROLL_VIEW, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return readSetting();
    }

    @Transactional
    public Setting saveSetting(CurrentUser user, UUID branch, Setting in) {
        Access.require(user, Permission.PAYROLL_APPROVE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        int n = jdbc.sql("UPDATE payroll_setting SET proration = ?, pf_enabled = ?, esi_enabled = ?, pt_enabled = ?, tds_enabled = ?, version = version + 1, updated_at = ?, updated_by = ? WHERE version = ?")
            .params(in.proration().name(), in.pf(), in.esi(), in.pt(), in.tds(), now(), user.userId(), in.version()).update();
        if (n == 0) {
            if (in.version() != 0 || jdbc.sql("SELECT count(*) FROM payroll_setting").query(Long.class).single() > 0)
                throw new UserError("setting-changed", "Someone else changed the payroll settings. Look again.");
            jdbc.sql("INSERT INTO payroll_setting (tenant_id, proration, pf_enabled, esi_enabled, pt_enabled, tds_enabled, version, updated_at, updated_by) VALUES (?, ?, ?, ?, ?, ?, 1, ?, ?)")
                .params(user.tenantId(), in.proration().name(), in.pf(), in.esi(), in.pt(), in.tds(), now(), user.userId()).update();
        }
        audit.record("payroll.setting_saved", "payroll_setting", user.tenantId(), branch, Map.of("proration", in.proration().name()));
        return readSetting();
    }

    private Setting readSetting() {
        return jdbc.sql("SELECT proration, pf_enabled, esi_enabled, pt_enabled, tds_enabled, version FROM payroll_setting")
            .query((rs, n) -> new Setting(Proration.valueOf(rs.getString(1)), rs.getBoolean(2), rs.getBoolean(3), rs.getBoolean(4), rs.getBoolean(5), rs.getInt(6)))
            .optional().orElse(new Setting(Proration.CALENDAR, true, true, true, true, 0));
    }

    @Transactional(readOnly = true)
    public List<Staff> staff(CurrentUser user, UUID branch) {
        Access.require(user, Permission.PAYROLL_VIEW, branch);
        TenantScope.apply(jdbc, user.tenantId());
        LocalDate first = YearMonth.from(new IstClock(clock).today()).atDay(1);
        return jdbc.sql("""
                SELECT m.id, m.full_name, p.sex, p.joined_on, p.left_on, p.pan, p.uan, coalesce(p.version, 0), s.basic_paise, s.hra_paise, s.other_paise, s.effective_from
                  FROM staff_member m LEFT JOIN payroll_staff p ON p.staff_id = m.id
                  LEFT JOIN LATERAL (SELECT * FROM salary_structure x WHERE x.staff_id = m.id AND x.effective_from <= ? ORDER BY x.effective_from DESC LIMIT 1) s ON true
                 WHERE m.status = 'ACTIVE' OR p.left_on IS NOT NULL ORDER BY m.full_name""").param(first)
            .query((rs, n) -> {
                long b = rs.getLong(9);
                boolean none = rs.wasNull();
                return new Staff(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getObject(4, LocalDate.class), rs.getObject(5, LocalDate.class),
                    rs.getString(6), rs.getString(7), rs.getInt(8), none ? null : rupees(b), none ? null : rupees(rs.getLong(10)), none ? null : rupees(rs.getLong(11)),
                    rs.getObject(12, LocalDate.class));
            }).list();
    }

    @Transactional
    public List<Staff> saveStaff(CurrentUser user, UUID branch, UUID staffId, SaveStaff in) {
        Access.require(user, Permission.PAYROLL_VIEW, branch);
        TenantScope.apply(jdbc, user.tenantId());
        if (jdbc.sql("SELECT count(*) FROM staff_member WHERE id = ?").param(staffId).query(Long.class).single() == 0)
            throw new UserError("staff-not-found", "That person is not on the staff list.");
        if (in.leftOn() != null && in.leftOn().isBefore(in.joinedOn())) throw new UserError("left-before-joined", "The leaving day is before the joining day.");
        int n = jdbc.sql("UPDATE payroll_staff SET sex = ?, joined_on = ?, left_on = ?, pan = ?, uan = ?, version = version + 1, updated_at = ?, updated_by = ? WHERE staff_id = ? AND version = ?")
            .params(in.sex(), in.joinedOn(), in.leftOn(), in.pan(), in.uan(), now(), user.userId(), staffId, in.version()).update();
        if (n == 0) {
            if (in.version() != 0 || jdbc.sql("SELECT count(*) FROM payroll_staff WHERE staff_id = ?").param(staffId).query(Long.class).single() > 0)
                throw new UserError("staff-changed", "Someone else changed these details. Look again.");
            jdbc.sql("INSERT INTO payroll_staff (tenant_id, staff_id, sex, joined_on, left_on, pan, uan, version, updated_at, updated_by) VALUES (?, ?, ?, ?, ?, ?, ?, 1, ?, ?)")
                .params(user.tenantId(), staffId, in.sex(), in.joinedOn(), in.leftOn(), in.pan(), in.uan(), now(), user.userId()).update();
        }
        audit.record("payroll.staff_saved", "staff_member", staffId, branch, Map.of("joined_on", in.joinedOn().toString(), "left_on", String.valueOf(in.leftOn())));
        return staff(user, branch);
    }

    @Transactional
    public List<Staff> addSalary(CurrentUser user, UUID branch, UUID staffId, NewSalary in) {
        Access.require(user, Permission.PAYROLL_VIEW, branch);
        TenantScope.apply(jdbc, user.tenantId());
        LocalDate from = YearMonth.parse(in.from()).atDay(1);
        if (jdbc.sql("SELECT count(*) FROM payroll_run WHERE month >= ? AND status = 'APPROVED'").param(from).query(Long.class).single() > 0)
            throw new UserError("month-paid", "Payroll from that month is already approved; start the new salary from a later month.");
        long basic = paise(in.basic());
        if (basic <= 0) throw new UserError("basic-needed", "The basic salary is needed.");
        try {
            jdbc.sql("""
                    INSERT INTO salary_structure (id, tenant_id, staff_id, effective_from, basic_paise, hra_paise, other_paise, created_at, created_by, created_name)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(Ids.newId(), user.tenantId(), staffId, from, basic, paise(in.hra()), paise(in.other()), now(), user.userId(), StaffNames.of(user)).update();
        } catch (DuplicateKeyException e) {
            throw new UserError("salary-exists", "There is already a salary from that month.");
        }
        audit.record("payroll.salary_added", "staff_member", staffId, branch, Map.of("from", in.from()));
        return staff(user, branch);
    }

    // ---------------------------------------------------------------- runs

    /** Prepares the month: every person with payroll details, a salary and days employed in the month. */
    @Transactional
    public Run prepare(CurrentUser user, UUID branch, NewRun in) {
        Access.require(user, Permission.PAYROLL_VIEW, branch);
        TenantScope.apply(jdbc, user.tenantId());
        YearMonth month = YearMonth.parse(in.month());
        if (month.isAfter(YearMonth.from(new IstClock(clock).today()))) throw new UserError("month-future", "That month has not started.");
        var s = readSetting();
        var rules = new PayrollMath.Rules(PayrollMath.Proration.valueOf(s.proration().name()), s.pf(), s.esi(), s.pt(), s.tds());
        UUID run = Ids.newId();
        record P(UUID staff, String sex, LocalDate joined, LocalDate left, UUID structure, long basic, long hra, long other) {}
        var people = jdbc.sql("""
                SELECT p.staff_id, p.sex, p.joined_on, p.left_on, s.id, s.basic_paise, s.hra_paise, s.other_paise
                  FROM payroll_staff p
                  JOIN LATERAL (SELECT * FROM salary_structure x WHERE x.staff_id = p.staff_id AND x.effective_from <= ? ORDER BY x.effective_from DESC LIMIT 1) s ON true""")
            .param(month.atDay(1))
            .query((rs, n) -> new P(rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, LocalDate.class), rs.getObject(4, LocalDate.class),
                rs.getObject(5, UUID.class), rs.getLong(6), rs.getLong(7), rs.getLong(8))).list();
        Instant from = month.atDay(1).atStartOfDay(ShiftMath.IST).toInstant(), to = month.plusMonths(1).atDay(1).atStartOfDay(ShiftMath.IST).toInstant();
        record S(P p, PayrollMath.Slip slip, int worked) {}
        List<S> slips = new ArrayList<>();
        long gross = 0, net = 0;
        for (var p : people) {
            if (PayrollMath.payableDays(month, p.joined(), p.left()) == 0) continue;
            var slip = PayrollMath.slip(month, p.joined(), p.left(), p.basic(), p.hra(), p.other(), PayrollMath.Sex.valueOf(p.sex()), rules);
            int worked = jdbc.sql("""
                    SELECT coalesce(sum(coalesce(confirmed_minutes, extract(epoch FROM out_at - in_at)::int / 60)), 0) FROM attendance_day
                     WHERE staff_id = ? AND status IN ('CLOSED', 'CONFIRMED') AND in_at >= ? AND in_at < ?""")
                .params(p.staff(), Timestamp.from(from), Timestamp.from(to)).query(Integer.class).single();
            slips.add(new S(p, slip, worked));
            gross += slip.gross(); net += slip.net();
        }
        try {   // the run with its totals first (a run is never changed after), then its payslips
            jdbc.sql("INSERT INTO payroll_run (id, tenant_id, month, status, proration, gross_paise, net_paise, created_at, created_by, created_name) VALUES (?, ?, ?, 'DRAFT', ?, ?, ?, ?, ?, ?)")
                .params(run, user.tenantId(), month.atDay(1), s.proration().name(), gross, net, now(), user.userId(), StaffNames.of(user)).update();
        } catch (DuplicateKeyException e) {
            throw new UserError("run-exists", "There is already a payroll for that month. Discard the draft first.");
        }
        for (var x : slips) {
            var slip = x.slip();
            jdbc.sql("""
                    INSERT INTO payslip (id, tenant_id, run_id, staff_id, structure_id, days_in_month, divisor, payable_days, worked_minutes, basic_paise, hra_paise,
                                         other_paise, gross_paise, pf_paise, esi_paise, pt_paise, tds_paise, net_paise) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(Ids.newId(), user.tenantId(), run, x.p().staff(), x.p().structure(), slip.daysInMonth(), slip.divisor(), slip.payableDays(), x.worked(), slip.basic(),
                    slip.hra(), slip.other(), slip.gross(), slip.pf(), slip.esi(), slip.pt(), slip.tds(), slip.net()).update();
        }
        audit.record("payroll.run_prepared", "payroll_run", run, branch, Map.of("month", in.month(), "net", rupees(net)));
        return run(user, run);
    }

    @Transactional(readOnly = true)
    public List<Run> runs(CurrentUser user, UUID branch) {
        Access.require(user, Permission.PAYROLL_VIEW, branch);
        TenantScope.apply(jdbc, user.tenantId());
        List<Run> out = new ArrayList<>();
        for (UUID id : jdbc.sql("SELECT id FROM payroll_run ORDER BY month DESC, created_at DESC LIMIT 24").query(UUID.class).list()) out.add(run(user, id));
        return out;
    }

    /** Approves (owners): the run is final and each person gets their payslip on WhatsApp; or discards a draft. */
    @Transactional
    public Run decide(CurrentUser user, UUID branch, UUID id, boolean approve) {
        Access.require(user, Permission.PAYROLL_APPROVE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        String status = jdbc.sql("SELECT status FROM payroll_run WHERE id = ? FOR UPDATE").param(id).query(String.class).optional()
            .orElseThrow(() -> new UserError("run-not-found", "That payroll was not found."));
        if (!status.equals("DRAFT")) throw new UserError("run-decided", "That payroll is already decided.");
        jdbc.sql("UPDATE payroll_run SET status = ?, decided_at = ?, decided_by = ?, decided_name = ? WHERE id = ?")
            .params(approve ? "APPROVED" : "DISCARDED", now(), user.userId(), StaffNames.of(user), id).update();
        var r = run(user, id);
        if (approve) {
            String hospital = jdbc.sql("SELECT name FROM tenant WHERE id = ?").param(user.tenantId()).query(String.class).single();
            YearMonth m = YearMonth.parse(r.month());
            for (var p : r.payslips()) {
                String phone = jdbc.sql("SELECT phone FROM staff_member WHERE id = ?").param(p.staffId()).query(String.class).single();
                notifications.send(new NotificationRequest(user.tenantId(), null, phone, Lang.EN, "payroll.payslip",
                    Map.of("hospital", hospital, "month", m.getMonth().getDisplayName(TextStyle.FULL, Locale.ENGLISH) + " " + m.getYear(), "net", p.net()),
                    "payslip:" + p.id()));
            }
        }
        audit.record(approve ? "payroll.run_approved" : "payroll.run_discarded", "payroll_run", id, branch, Map.of("month", r.month(), "net", r.net()));
        return r;
    }

    /** One's own approved payslips (ROSTER_VIEW). */
    @Transactional(readOnly = true)
    public List<Payslip> mine(CurrentUser user, UUID branch) {
        Access.require(user, Permission.ROSTER_VIEW, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return slips("p.staff_id IN (SELECT id FROM staff_member WHERE user_id = ?) AND r.status = 'APPROVED'", user.userId());
    }

    private Run run(CurrentUser user, UUID id) {
        record H(String month, RunStatus status, Proration p, long gross, long net, String cn, Instant ca, String dn, Instant da) {}
        var h = jdbc.sql("SELECT month, status, proration, gross_paise, net_paise, created_name, created_at, decided_name, decided_at FROM payroll_run WHERE id = ?").param(id)
            .query((rs, n) -> new H(YearMonth.from(rs.getObject(1, LocalDate.class)).toString(), RunStatus.valueOf(rs.getString(2)), Proration.valueOf(rs.getString(3)),
                rs.getLong(4), rs.getLong(5), rs.getString(6), rs.getTimestamp(7).toInstant(), rs.getString(8),
                rs.getTimestamp(9) == null ? null : rs.getTimestamp(9).toInstant())).optional()
            .orElseThrow(() -> new UserError("run-not-found", "That payroll was not found."));
        LocalDate first = YearMonth.parse(h.month()).atDay(1);
        var skipped = jdbc.sql("""
                SELECT m.full_name FROM staff_member m WHERE m.status = 'ACTIVE' AND NOT EXISTS (SELECT 1 FROM payslip p WHERE p.run_id = ? AND p.staff_id = m.id)
                   AND (NOT EXISTS (SELECT 1 FROM payroll_staff x WHERE x.staff_id = m.id)
                        OR NOT EXISTS (SELECT 1 FROM salary_structure s WHERE s.staff_id = m.id AND s.effective_from <= ?)) ORDER BY m.full_name""")
            .params(id, first).query(String.class).list();
        return new Run(id, h.month(), h.status(), h.p(), rupees(h.gross()), rupees(h.net()), h.cn(), h.ca(), h.dn(), h.da(), skipped, slips("p.run_id = ?", id));
    }

    private List<Payslip> slips(String where, Object... params) {
        return jdbc.sql("""
                SELECT p.*, m.full_name, r.month, r.status FROM payslip p JOIN staff_member m ON m.id = p.staff_id JOIN payroll_run r ON r.id = p.run_id
                 WHERE """ + " " + where + " ORDER BY r.month DESC, m.full_name").params(params)
            .query((rs, n) -> new Payslip(rs.getObject("id", UUID.class), rs.getObject("staff_id", UUID.class), rs.getString("full_name"),
                YearMonth.from(rs.getObject("month", LocalDate.class)).toString(), rs.getInt("days_in_month"), rs.getInt("divisor"), rs.getInt("payable_days"),
                rs.getInt("worked_minutes"), rupees(rs.getLong("basic_paise")), rupees(rs.getLong("hra_paise")), rupees(rs.getLong("other_paise")),
                rupees(rs.getLong("gross_paise")), rupees(rs.getLong("pf_paise")), rupees(rs.getLong("esi_paise")), rupees(rs.getLong("pt_paise")),
                rupees(rs.getLong("tds_paise")), rupees(rs.getLong("net_paise")), rs.getString("status"))).list();
    }

    static String rupees(long paise) { return BigDecimal.valueOf(paise, 2).toPlainString(); }

    static long paise(String rupees) { return new BigDecimal(rupees).movePointRight(2).longValueExact(); }

    private Timestamp now() { return Timestamp.from(clock.instant()); }
}
