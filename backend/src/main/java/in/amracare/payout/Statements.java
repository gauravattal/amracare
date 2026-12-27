package in.amracare.payout;

import in.amracare.audit.AuditLog;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.identity.StaffNames;
import in.amracare.payout.PayoutDtos.*;
import in.amracare.shared.Ids;
import in.amracare.shared.IstClock;
import in.amracare.shared.UserError;
import in.amracare.tenancy.Facilities;
import in.amracare.tenancy.TenantScope;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.HtmlUtils;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;

/**
 * DEV-076 (handbook 9ba): doctors' engagement and PAN, the hospital's TDS settings, and the monthly statements written
 * when a payout month is closed (one per doctor with lines that month, insert-only), through {@link StatementMath}.
 * The tax year's fees and TDS are counted across the hospital's branches (the hospital deducts the tax).
 */
@Service
public class Statements {
    /** Income-tax Act 2025 s. 393(1) (earlier s. 194J): 10%, 20% without a PAN, over ₹50,000 a tax year (from 1 April 2025). */
    static final StatementMath.Setting DEFAULT = new StatementMath.Setting(1000, 2000, 5_000_000);
    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final Clock clock;
    private final Facilities facilities;

    Statements(JdbcClient jdbc, AuditLog audit, Clock clock, Facilities facilities) {
        this.jdbc = jdbc; this.audit = audit; this.clock = clock; this.facilities = facilities;
    }

    // ---------------------------------------------------------------- doctors and settings (PAYOUT_MANAGE)

    @Transactional(readOnly = true)
    public List<Doctor> doctors(CurrentUser user, UUID branch) {
        Access.require(user, Permission.PAYOUT_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return jdbc.sql("""
                SELECT d.id, d.full_name, coalesce(p.engagement, 'VISITING'), p.pan, coalesce(p.version, 0)
                  FROM doctor d LEFT JOIN payout_doctor p ON p.doctor_id = d.id WHERE d.active ORDER BY d.full_name""")
            .query((rs, n) -> new Doctor(rs.getObject(1, UUID.class), rs.getString(2), Engagement.valueOf(rs.getString(3)), rs.getString(4), rs.getInt(5))).list();
    }

    @Transactional
    public List<Doctor> saveDoctor(CurrentUser user, UUID branch, UUID doctorId, SaveDoctor in) {
        Access.require(user, Permission.PAYOUT_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        if (jdbc.sql("SELECT count(*) FROM doctor WHERE id = ?").param(doctorId).query(Long.class).single() == 0)
            throw new UserError("doctor-not-found", "That doctor was not found.");
        var now = Timestamp.from(clock.instant());
        int changed = jdbc.sql("""
                UPDATE payout_doctor SET engagement = ?, pan = ?, version = version + 1, updated_at = ?, updated_by = ? WHERE doctor_id = ? AND version = ?""")
            .params(in.engagement().name(), in.pan(), now, user.userId(), doctorId, in.version()).update();
        if (changed == 0) {
            if (in.version() != 0 || jdbc.sql("SELECT count(*) FROM payout_doctor WHERE doctor_id = ?").param(doctorId).query(Long.class).single() > 0)
                throw new UserError("doctor-changed", "Someone else changed this doctor's details. Look again.");
            jdbc.sql("INSERT INTO payout_doctor (tenant_id, doctor_id, engagement, pan, version, updated_at, updated_by) VALUES (?, ?, ?, ?, 1, ?, ?)")
                .params(user.tenantId(), doctorId, in.engagement().name(), in.pan(), now, user.userId()).update();
        }
        audit.record("payout.doctor_saved", "doctor", doctorId, branch, Map.of("engagement", in.engagement().name(), "pan", in.pan() == null ? "none" : "given"));
        return doctors(user, branch);
    }

    @Transactional(readOnly = true)
    public Setting setting(CurrentUser user, UUID branch) {
        Access.require(user, Permission.PAYOUT_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        var s = read();
        int v = jdbc.sql("SELECT coalesce(max(version), 0) FROM payout_setting").query(Integer.class).single();
        return new Setting(pct(s.rateBp()), pct(s.noPanRateBp()), Payouts.rupees(s.thresholdPaise()), v);
    }

    @Transactional
    public Setting saveSetting(CurrentUser user, UUID branch, SaveSetting in) {
        Access.require(user, Permission.PAYOUT_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        int rate = new BigDecimal(in.tdsRate()).movePointRight(2).intValueExact(), noPan = new BigDecimal(in.noPanRate()).movePointRight(2).intValueExact();
        if (rate > 5000 || noPan > 5000) throw new UserError("bad-rate", "A TDS rate is at most 50%.");
        if (noPan < rate) throw new UserError("no-pan-rate-lower", "The rate without a PAN cannot be lower than the usual rate.");
        long threshold = Payouts.paise(in.threshold());
        var now = Timestamp.from(clock.instant());
        int changed = jdbc.sql("""
                UPDATE payout_setting SET tds_rate_bp = ?, no_pan_rate_bp = ?, threshold_paise = ?, version = version + 1, updated_at = ?, updated_by = ? WHERE version = ?""")
            .params(rate, noPan, threshold, now, user.userId(), in.version()).update();
        if (changed == 0) {
            if (in.version() != 0 || jdbc.sql("SELECT count(*) FROM payout_setting").query(Long.class).single() > 0)
                throw new UserError("setting-changed", "Someone else changed the TDS settings. Look again.");
            jdbc.sql("INSERT INTO payout_setting (tenant_id, tds_rate_bp, no_pan_rate_bp, threshold_paise, version, updated_at, updated_by) VALUES (?, ?, ?, ?, 1, ?, ?)")
                .params(user.tenantId(), rate, noPan, threshold, now, user.userId()).update();
        }
        audit.record("payout.tds_setting_saved", "payout_setting", user.tenantId(), branch,
            Map.of("rate", in.tdsRate(), "no_pan_rate", in.noPanRate(), "threshold", in.threshold()));
        return setting(user, branch);
    }

    private StatementMath.Setting read() {
        return jdbc.sql("SELECT tds_rate_bp, no_pan_rate_bp, threshold_paise FROM payout_setting")
            .query((rs, n) -> new StatementMath.Setting(rs.getInt(1), rs.getInt(2), rs.getLong(3))).optional().orElse(DEFAULT);
    }

    // ---------------------------------------------------------------- statements

    /** Writes the statements of a closed month that has none yet (called by Payouts.close, and for months closed before DEV-076). */
    @Transactional(propagation = Propagation.MANDATORY)
    void make(CurrentUser user, UUID branch, LocalDate month) {
        // one closing at a time per hospital, so the tax year's figures are read and written in order
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(?, 76))").param("payout-statements:" + user.tenantId()).query((rs, n) -> 1).single();
        if (jdbc.sql("SELECT count(*) FROM payout_month WHERE facility_id = ? AND month = ?").params(branch, month).query(Long.class).single() == 0) return;
        record Earned(UUID doctor, int lines, long paise) {}
        var earned = jdbc.sql("""
                SELECT l.doctor_id, count(*), sum(l.amount_paise) FROM payout_line l
                 WHERE l.facility_id = ? AND l.month = ? AND NOT EXISTS (SELECT 1 FROM payout_statement s WHERE s.facility_id = l.facility_id AND s.month = l.month AND s.doctor_id = l.doctor_id)
                 GROUP BY l.doctor_id""").params(branch, month)
            .query((rs, n) -> new Earned(rs.getObject(1, UUID.class), rs.getInt(2), rs.getLong(3))).list();
        if (earned.isEmpty()) return;
        var setting = read();
        LocalDate year = StatementMath.taxYearStart(month);
        for (var e : earned) {
            record Profile(String engagement, String pan) {}
            var p = jdbc.sql("SELECT engagement, pan FROM payout_doctor WHERE doctor_id = ?").param(e.doctor())
                .query((rs, n) -> new Profile(rs.getString(1), rs.getString(2))).optional().orElse(new Profile("VISITING", null));
            // the tax year's statements already written at any of the hospital's branches, in the order they were closed
            long yearEarned = jdbc.sql("SELECT coalesce(sum(earned_paise), 0) FROM payout_statement WHERE doctor_id = ? AND tax_year_start = ?")
                .params(e.doctor(), year).query(Long.class).single();
            long yearTds = jdbc.sql("SELECT coalesce(sum(tds_paise), 0) FROM payout_statement WHERE doctor_id = ? AND tax_year_start = ?")
                .params(e.doctor(), year).query(Long.class).single();
            long carriedIn = jdbc.sql("SELECT carried_out_paise FROM payout_statement WHERE doctor_id = ? AND facility_id = ? AND month < ? ORDER BY month DESC LIMIT 1")
                .params(e.doctor(), branch, month).query(Long.class).optional().orElse(0L);
            var r = StatementMath.of(e.paise(), yearEarned, yearTds, carriedIn, StatementMath.Engagement.valueOf(p.engagement()), p.pan() != null, setting);
            jdbc.sql("""
                    INSERT INTO payout_statement (id, tenant_id, facility_id, doctor_id, month, tax_year_start, engagement, pan, lines, earned_paise, year_earned_paise,
                                                  tds_rate_bp, threshold_paise, tds_paise, year_tds_paise, carried_in_paise, payable_paise, carried_out_paise,
                                                  created_at, created_by, created_name)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(Ids.newId(), user.tenantId(), branch, e.doctor(), month, year, p.engagement(), p.pan(), e.lines(), e.paise(), r.yearEarned(), r.rateBp(),
                    setting.thresholdPaise(), r.tds(), r.yearTds(), carriedIn, r.payable(), r.carriedOut(), Timestamp.from(clock.instant()), user.userId(),
                    StaffNames.of(user)).update();
        }
    }

    @Transactional
    public List<Statement> forMonth(CurrentUser user, UUID branch, String month) {
        Access.require(user, Permission.PAYROLL_VIEW, branch);
        TenantScope.apply(jdbc, user.tenantId());
        LocalDate m = Payouts.parse(month);
        make(user, branch, m);   // a month closed before statements existed gets them now
        return list("s.facility_id = ? AND s.month = ?", branch, m);
    }

    @Transactional
    public String print(CurrentUser user, UUID branch, UUID id) {
        Access.require(user, Permission.PAYROLL_VIEW, branch);
        TenantScope.apply(jdbc, user.tenantId());
        var s = list("s.facility_id = ? AND s.id = ?", branch, id).stream().findFirst()
            .orElseThrow(() -> new UserError("statement-not-found", "That statement was not found at this branch."));
        var h = facilities.header(user.tenantId(), branch).orElse(new Facilities.Header("", "", ""));
        var lines = jdbc.sql("""
                SELECT b.number, bl.description, l.amount_paise, l.received_paise, l.payable_paise, l.created_at
                  FROM payout_line l JOIN bill b ON b.id = l.bill_id JOIN payout_basis pb ON pb.id = l.basis_id JOIN bill_line bl ON bl.id = pb.bill_line_id
                 WHERE l.facility_id = ? AND l.month = ? AND l.doctor_id = ? ORDER BY l.created_at, l.id""").params(branch, Payouts.parse(s.month()), s.doctorId())
            .query((rs, n) -> "<tr><td>" + LocalDate.ofInstant(rs.getTimestamp(6).toInstant(), IstClock.IST) + "</td><td>" + esc(rs.getString(1)) + "</td><td>"
                + esc(rs.getString(2)) + "</td><td class=\"r\">" + Payouts.rupees(rs.getLong(4)) + " of " + Payouts.rupees(rs.getLong(5)) + "</td><td class=\"r\">"
                + Payouts.rupees(rs.getLong(3)) + "</td></tr>").list();
        audit.record("payout.statement_printed", "payout_statement", id, branch, Map.of("month", s.month()));
        boolean visiting = s.engagement() == Engagement.VISITING;
        String tdsRows = visiting
            ? row("TDS on professional fees, Income-tax Act 2025 s. 393(1) (earlier s. 194J), at " + s.tdsRate() + "%"
                + (s.pan() == null ? " (no PAN given)" : ""), "-" + s.tds())
              + row("Tax year " + s.taxYear() + " to date: fees ₹" + s.yearEarned() + " (TDS applies above ₹" + s.threshold() + "), TDS ₹" + s.yearTds(), "")
            : row("Salaried: paid through payroll; tax is deducted there", "");
        return """
            <!DOCTYPE html><html lang="en"><head><meta charset="utf-8"><title>Payout statement %s %s</title><style>
            @page { size: A4; margin: 14mm; } body { font-family: 'Noto Sans', Arial, sans-serif; font-size: 10pt; } h1 { font-size: 13pt; margin: 0; }
            table { border-collapse: collapse; width: 100%%; margin-top: 4mm; } td, th { border-bottom: 1px solid #ccc; padding: 2px 4px; text-align: left; }
            .r { text-align: right; } .sum td { border: none; } .total td { font-weight: bold; border-top: 2px solid #000; }
            .sign { margin-top: 16mm; border-top: 1px solid #000; width: 45%%; padding-top: 2px; display: inline-block; margin-right: 8%%; }
            </style></head><body><h1>%s</h1><p>%s, %s</p>
            <p><b>Payout statement for %s</b><br>%s%s · %s</p>
            <table><thead><tr><th>Date</th><th>Bill</th><th>Charge</th><th class="r">Paid on the bill</th><th class="r">Payout</th></tr></thead><tbody>%s</tbody></table>
            <table class="sum"><tbody>%s%s%s%s<tr class="total"><td>Payable</td><td class="r">₹%s</td></tr>%s</tbody></table>
            <p class="sign">Prepared by: %s</p><p class="sign">Received by: %s</p></body></html>
            """.formatted(esc(s.doctorName()), s.month(), esc(h.hospital()), esc(h.branch()), esc(h.city()), monthName(s.month()), esc(s.doctorName()),
                s.pan() == null ? "" : " · PAN " + esc(s.pan()), visiting ? "Visiting consultant" : "Salaried", String.join("", lines),
                row("Payouts this month (" + s.lines() + " lines)", s.earned()),
                s.carriedIn().equals("0.00") ? "" : row("Carried in from the last statement (more given back than earned)", s.carriedIn()),
                tdsRows, "", s.payable(), s.carriedOut().equals("0.00") ? "" : row("Carried to the next statement", s.carriedOut()),
                esc(s.createdName()), esc(s.doctorName()));
    }

    private List<Statement> list(String where, Object... params) {
        return jdbc.sql("""
                SELECT s.id, s.doctor_id, d.full_name, s.month, s.tax_year_start, s.engagement, s.pan, s.lines, s.earned_paise, s.year_earned_paise, s.tds_rate_bp,
                       s.threshold_paise, s.tds_paise, s.year_tds_paise, s.carried_in_paise, s.payable_paise, s.carried_out_paise, s.created_name, s.created_at
                  FROM payout_statement s JOIN doctor d ON d.id = s.doctor_id WHERE """ + " " + where + " ORDER BY d.full_name").params(params)
            .query((rs, n) -> {
                LocalDate year = rs.getObject(5, LocalDate.class);
                return new Statement(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), YearMonth.from(rs.getObject(4, LocalDate.class)).toString(),
                    year.getYear() + "-" + String.format("%02d", (year.getYear() + 1) % 100), Engagement.valueOf(rs.getString(6)), rs.getString(7), rs.getInt(8),
                    Payouts.rupees(rs.getLong(9)), Payouts.rupees(rs.getLong(10)), pct(rs.getInt(11)), Payouts.rupees(rs.getLong(12)), Payouts.rupees(rs.getLong(13)),
                    Payouts.rupees(rs.getLong(14)), Payouts.rupees(rs.getLong(15)), Payouts.rupees(rs.getLong(16)), Payouts.rupees(rs.getLong(17)),
                    rs.getString(18), rs.getTimestamp(19).toInstant());
            }).list();
    }

    private static String row(String label, String amount) {
        return "<tr><td>" + esc(label) + "</td><td class=\"r\">" + (amount.isEmpty() ? "" : "₹" + esc(amount)) + "</td></tr>";
    }

    static String pct(int bp) { return BigDecimal.valueOf(bp, 2).toPlainString(); }

    private static String monthName(String month) {
        YearMonth m = YearMonth.parse(month);
        return m.getMonth().getDisplayName(java.time.format.TextStyle.FULL, Locale.ENGLISH) + " " + m.getYear();
    }

    private static String esc(String s) { return s == null ? "" : HtmlUtils.htmlEscape(s, "UTF-8"); }
}
