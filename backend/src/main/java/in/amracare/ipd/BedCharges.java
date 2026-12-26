package in.amracare.ipd;

import in.amracare.audit.AuditLog;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.ipd.BedDays.Day;
import in.amracare.ipd.BedDays.Stay;
import in.amracare.ipd.ChargeDtos.Rule;
import in.amracare.ipd.ChargeDtos.Setting;
import in.amracare.shared.Ids;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * DEV-056 bed charges (handbook 9ap). The branch's bed-day rule (SETTINGS_MANAGE) is copied onto each admission.
 * {@link #post} brings an admission's bed day lines up to a moment: a line for every bed day begun, at the dearest bed
 * of that day; a posted day whose bed changed (a transfer) is reversed and posted again. The admission row is locked
 * while it does so. Called at admission, at transfer, and every 15 minutes by {@link BedChargeJob}; the discharge
 * (DEV-059) will call it with the discharge time.
 */
@Service
public class BedCharges {
    static final String JOB = "bed-charges", JOB_NAME = "Bed charges";
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);
    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final Clock clock;

    BedCharges(JdbcClient jdbc, AuditLog audit, Clock clock) { this.jdbc = jdbc; this.audit = audit; this.clock = clock; }

    // ---------------------------------------------------------------- the setting

    @Transactional(readOnly = true)
    public Setting setting(CurrentUser user, UUID branch) {
        if (!Access.can(user, Permission.SETTINGS_MANAGE, branch) && !Access.can(user, Permission.BED_MANAGE, branch)) Access.require(user, Permission.BILL_CREATE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return read(branch);
    }

    @Transactional
    public Setting save(CurrentUser user, UUID branch, Setting in) {
        Access.require(user, Permission.SETTINGS_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        Integer version = jdbc.sql("SELECT version FROM ipd_setting WHERE facility_id = ? FOR UPDATE").param(branch).query(Integer.class).optional().orElse(null);
        Timestamp now = Timestamp.from(clock.instant());
        if (version == null) {
            if (in.version() > 1) throw new UserError("setting-changed", "Someone changed this setting. Look again.");
            jdbc.sql("INSERT INTO ipd_setting (tenant_id, facility_id, bed_day_rule, min_stay_hours, low_deposit_paise, updated_at, updated_by) VALUES (?, ?, ?, ?, ?, ?, ?)")
                .params(user.tenantId(), branch, in.bedDayRule().name(), in.minStayHours(), in.lowDepositPaise(), now, user.userId()).update();
        } else {
            if (in.version() != version) throw new UserError("setting-changed", "Someone changed this setting. Look again.");
            jdbc.sql("UPDATE ipd_setting SET bed_day_rule = ?, min_stay_hours = ?, low_deposit_paise = coalesce(?, low_deposit_paise), version = version + 1, updated_at = ?, updated_by = ? WHERE facility_id = ?")
                .params(in.bedDayRule().name(), in.minStayHours(), in.lowDeposit() == null ? null : in.lowDepositPaise(), now, user.userId(), branch).update();
        }
        audit.record("ipd.bed_rule_set", "facility", branch, branch, Map.of("rule", in.bedDayRule().name(), "minStayHours", in.minStayHours(), "lowDeposit", read(branch).lowDeposit()));
        return read(branch);
    }

    /** The branch's rule now: calendar days and 6 hours until it is set. */
    Setting read(UUID branch) {
        return jdbc.sql("SELECT bed_day_rule, min_stay_hours, version, low_deposit_paise FROM ipd_setting WHERE facility_id = ?").param(branch)
            .query((rs, n) -> new Setting(Rule.valueOf(rs.getString(1)), rs.getInt(2), rs.getInt(3), Beds.rupees(rs.getLong(4)))).optional()
            .orElse(new Setting(Rule.CALENDAR_DAY, 6, 1, "5000.00"));
    }

    // ---------------------------------------------------------------- posting

    /** Brings the admission's bed day lines up to {@code until}. Returns how many lines were written. Needs the tenant scope and a transaction. */
    @Transactional
    public int post(UUID tenant, UUID admissionId, Instant until, String by, String byName) {
        var a = jdbc.sql("SELECT facility_id, bed_day_rule, min_stay_hours, status FROM admission WHERE id = ? FOR UPDATE").param(admissionId)
            .query((rs, n) -> new Object[]{rs.getObject(1, UUID.class), BedDays.Rule.valueOf(rs.getString(2)), rs.getInt(3), rs.getString(4)}).single();
        List<Stay> stays = jdbc.sql("""
                SELECT s.started_at, s.ended_at, c.id, ci.id, ci.price_paise, c.name, b.code FROM bed_assignment s JOIN bed b ON b.id = s.bed_id
                  JOIN bed_class c ON c.id = b.bed_class_id JOIN charge_item ci ON ci.id = c.charge_item_id
                 WHERE s.admission_id = ? ORDER BY s.started_at, s.id""").param(admissionId)
            .query((rs, n) -> new Stay(rs.getTimestamp(1).toInstant(), rs.getTimestamp(2) == null ? null : rs.getTimestamp(2).toInstant(),
                rs.getObject(3, UUID.class), rs.getObject(4, UUID.class), rs.getLong(5), rs.getString(6), rs.getString(7))).list();
        if (stays.isEmpty()) return 0;
        record Posted(UUID id, int seq, UUID item, UUID cls, long amount) {}
        Map<Integer, Posted> posted = new HashMap<>();
        jdbc.sql("""
                SELECT c.id, c.bed_day, c.bed_seq, c.charge_item_id, c.bed_class_id, c.amount_paise FROM ipd_charge c
                 WHERE c.admission_id = ? AND c.kind = 'BED' AND c.reverses IS NULL AND NOT EXISTS (SELECT 1 FROM ipd_charge r WHERE r.reverses = c.id)""").param(admissionId)
            .query((rs, n) -> posted.put(rs.getInt(2), new Posted(rs.getObject(1, UUID.class), rs.getInt(3), rs.getObject(4, UUID.class), rs.getObject(5, UUID.class), rs.getLong(6)))).list();
        Map<Integer, Integer> lastSeq = new HashMap<>();
        jdbc.sql("SELECT bed_day, max(bed_seq) FROM ipd_charge WHERE admission_id = ? AND kind = 'BED' GROUP BY bed_day").param(admissionId)
            .query((rs, n) -> lastSeq.put(rs.getInt(1), rs.getInt(2))).list();
        List<Day> days = BedDays.days((BedDays.Rule) a[1], (Integer) a[2], stays, until);
        Timestamp now = Timestamp.from(clock.instant());
        int written = 0, reposted = 0;
        UUID group = null;
        for (Day d : days) {
            Stay at = d.chargedAt();
            var item = jdbc.sql("SELECT price_paise, tax_category, sac_code FROM charge_item WHERE id = ?").param(at.chargeItemId())
                .query((rs, n) -> new Object[]{rs.getLong(1), rs.getString(2), rs.getString(3)}).single();
            long amount = (Long) item[0];
            Posted p = posted.get(d.n());
            if (p != null && p.item().equals(at.chargeItemId()) && p.cls().equals(at.bedClassId()) && p.amount() == amount) continue;
            if (group == null) group = Ids.newId();
            if (p != null) {   // the day's bed changed: reverse the line, then post the day again
                jdbc.sql("""
                    INSERT INTO ipd_charge (id, tenant_id, facility_id, admission_id, kind, description, qty_units, amount_paise, gst_rate, hsn_sac, group_id,
                                            reverses, reason, charged_at, charged_by, charged_name, bed_day, bed_day_start, bed_seq, charge_item_id, bed_class_id)
                    SELECT ?, tenant_id, facility_id, admission_id, kind, description, -1, -amount_paise, gst_rate, hsn_sac, ?, id, ?, ?, ?, ?, bed_day, bed_day_start, bed_seq,
                           charge_item_id, bed_class_id FROM ipd_charge WHERE id = ?""")
                    .params(Ids.newId(), group, "Bed changed: day " + d.n() + " is now " + at.className(), now, by, byName, p.id()).update();
                written++; reposted++;
            }
            int seq = lastSeq.getOrDefault(d.n(), 0) + 1;
            String desc = "Bed day " + d.n() + " (" + DAY.format(d.date()) + ") · " + at.className() + " · bed " + at.bedCode();
            jdbc.sql("""
                INSERT INTO ipd_charge (id, tenant_id, facility_id, admission_id, kind, description, qty_units, amount_paise, gst_rate, hsn_sac, group_id,
                                        charged_at, charged_by, charged_name, bed_day, bed_day_start, bed_seq, charge_item_id, bed_class_id)
                VALUES (?, ?, ?, ?, 'BED', ?, 1, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(Ids.newId(), tenant, a[0], admissionId, desc, amount, gst((String) item[1]), item[2], group, now, by, byName, d.n(),
                    Timestamp.from(d.start()), seq, at.chargeItemId(), at.bedClassId()).update();
            written++;
        }
        // DEV-059: days posted beyond the stay's end (a discharge or death recorded later) are reversed
        for (var e : posted.entrySet()) {
            if (e.getKey() <= days.size()) continue;
            if (group == null) group = Ids.newId();
            jdbc.sql("""
                INSERT INTO ipd_charge (id, tenant_id, facility_id, admission_id, kind, description, qty_units, amount_paise, gst_rate, hsn_sac, group_id,
                                        reverses, reason, charged_at, charged_by, charged_name, bed_day, bed_day_start, bed_seq, charge_item_id, bed_class_id)
                SELECT ?, tenant_id, facility_id, admission_id, kind, description, -1, -amount_paise, gst_rate, hsn_sac, ?, id, ?, ?, ?, ?, bed_day, bed_day_start, bed_seq,
                       charge_item_id, bed_class_id FROM ipd_charge WHERE id = ?""")
                .params(Ids.newId(), group, "After the stay ended: day " + e.getKey(), now, by, byName, e.getValue().id()).update();
            written++; reposted++;
        }
        if (written > 0)
            audit.recordSystem(tenant, JOB, "ipd.bed_days_posted", "admission", admissionId, Map.of("days", days.size(), "lines", written, "reposted", reposted,
                "rule", a[1].toString(), "until", until.toString()));
        return written;
    }

    private static BigDecimal gst(String category) {
        return in.amracare.billing.BillingDtos.TaxCategory.valueOf(category).rate();
    }
}
