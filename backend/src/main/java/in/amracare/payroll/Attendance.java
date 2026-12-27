package in.amracare.payroll;

import in.amracare.audit.AuditLog;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.identity.StaffNames;
import in.amracare.payroll.AttendanceDtos.*;
import in.amracare.shared.Ids;
import in.amracare.shared.IstClock;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * DEV-078 (handbook 9bc, EC-52): checking in and out from the phone. Staff (ROSTER_VIEW, on the branch's staff list)
 * punch for themselves, with the phone's location (inside the branch's radius, accuracy good enough) and a selfie
 * when the branch asks for one. A check-in left open is flagged by {@link AttendanceJob} the next morning; then only a
 * supervisor (ROSTER_MANAGE, not for their own day) confirms the hours. Selfies are erased after {@link #SELFIE_DAYS}.
 */
@Service
public class Attendance {
    static final int SELFIE_DAYS = 90;
    static final int MAX_SELFIE = 1_048_576;
    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final Clock clock;

    Attendance(JdbcClient jdbc, AuditLog audit, Clock clock) { this.jdbc = jdbc; this.audit = audit; this.clock = clock; }

    // ---------------------------------------------------------------- settings

    @Transactional(readOnly = true)
    public Setting setting(CurrentUser user, UUID branch) {
        Access.require(user, Permission.ROSTER_VIEW, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return readSetting(branch);
    }

    @Transactional
    public Setting saveSetting(CurrentUser user, UUID branch, SaveSetting in) {
        Access.require(user, Permission.ROSTER_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        int n = jdbc.sql("""
                UPDATE attendance_setting SET latitude = ?, longitude = ?, radius_m = ?, max_accuracy_m = ?, selfie_required = ?, version = version + 1,
                       updated_at = ?, updated_by = ? WHERE facility_id = ? AND version = ?""")
            .params(in.latitude(), in.longitude(), in.radiusM(), in.maxAccuracyM(), in.selfieRequired(), now(), user.userId(), branch, in.version()).update();
        if (n == 0) {
            if (in.version() != 0 || jdbc.sql("SELECT count(*) FROM attendance_setting WHERE facility_id = ?").param(branch).query(Long.class).single() > 0)
                throw new UserError("setting-changed", "Someone else changed the attendance settings. Look again.");
            jdbc.sql("""
                    INSERT INTO attendance_setting (tenant_id, facility_id, latitude, longitude, radius_m, max_accuracy_m, selfie_required, version, updated_at, updated_by)
                    VALUES (?, ?, ?, ?, ?, ?, ?, 1, ?, ?)""")
                .params(user.tenantId(), branch, in.latitude(), in.longitude(), in.radiusM(), in.maxAccuracyM(), in.selfieRequired(), now(), user.userId()).update();
        }
        audit.record("attendance.setting_saved", "facility", branch, branch, Map.of("radius_m", in.radiusM(), "selfie", in.selfieRequired()));
        return readSetting(branch);
    }

    private Setting readSetting(UUID branch) {
        return jdbc.sql("SELECT latitude, longitude, radius_m, max_accuracy_m, selfie_required, version FROM attendance_setting WHERE facility_id = ?").param(branch)
            .query((rs, n) -> new Setting(str(rs.getBigDecimal(1)), str(rs.getBigDecimal(2)), rs.getInt(3), rs.getInt(4), rs.getBoolean(5), rs.getInt(6))).optional()
            .orElse(new Setting(null, null, 150, 100, true, 0));
    }

    // ---------------------------------------------------------------- punching

    @Transactional(readOnly = true)
    public Mine mine(CurrentUser user, UUID branch) {
        Access.require(user, Permission.ROSTER_VIEW, branch);
        TenantScope.apply(jdbc, user.tenantId());
        var s = readSetting(branch);
        UUID me = myStaffId(user, branch).orElse(null);
        if (me == null) return new Mine(false, null, s.selfieRequired(), s.latitude() != null, List.of());
        var open = days("a.staff_id = ? AND a.status IN ('OPEN', 'FLAGGED')", me).stream().findFirst().orElse(null);
        var recent = days("a.staff_id = ? AND a.in_at > ?", me, Timestamp.from(clock.instant().minus(14, ChronoUnit.DAYS)));
        return new Mine(true, open, s.selfieRequired(), s.latitude() != null, recent);
    }

    /** A check-in or check-out at the branch: inside its radius, with a selfie if it asks; the same uploadId is saved once. */
    @Transactional
    public Mine punch(CurrentUser user, UUID branch, String kind, BigDecimal lat, BigDecimal lng, int accuracy, String uploadId, byte[] selfie) {
        Access.require(user, Permission.ROSTER_VIEW, branch);
        TenantScope.apply(jdbc, user.tenantId());
        if (!kind.equals("IN") && !kind.equals("OUT")) throw new UserError("bad-kind", "Check in or check out.");
        if (uploadId == null || !uploadId.matches("^[A-Za-z0-9_-]{8,64}$")) throw new UserError("bad-upload-id", "The request had no upload id.");
        UUID me = myStaffId(user, branch).orElseThrow(() -> new UserError("not-on-roster", "You are not on this branch's staff list."));
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(?, 78))").param("attendance:" + me).query((rs, n) -> 1).single();
        if (jdbc.sql("SELECT count(*) FROM attendance_punch WHERE staff_id = ? AND upload_id = ?").params(me, uploadId).query(Long.class).single() > 0)
            return mine(user, branch);   // the same punch sent again
        var s = readSetting(branch);
        if (s.latitude() == null) throw new UserError("place-not-set", "The branch's location is not set. Ask the administrator.");
        if (accuracy > s.maxAccuracyM()) throw new UserError("location-poor", "The phone's location is not exact enough (±" + accuracy + " m). Step outside or turn on GPS.");
        int distance = AttendanceMath.distanceMetres(lat.doubleValue(), lng.doubleValue(), Double.parseDouble(s.latitude()), Double.parseDouble(s.longitude()));
        if (distance > s.radiusM() + accuracy) throw new UserError("outside-branch", "You are " + distance + " m from the branch; check in there.");
        if (selfie == null && s.selfieRequired()) throw new UserError("selfie-needed", "This branch asks for a selfie.");
        if (selfie != null && !jpeg(selfie)) throw new UserError("selfie-type", "The selfie must be a JPEG photo.");
        if (selfie != null && selfie.length > MAX_SELFIE) throw new UserError("selfie-size", "The selfie must be at most 1 MB.");
        Instant now = clock.instant();
        record Open(UUID id, String status, Instant in) {}
        var open = jdbc.sql("SELECT id, status, in_at FROM attendance_day WHERE staff_id = ? AND status IN ('OPEN', 'FLAGGED') FOR UPDATE").param(me)
            .query((rs, n) -> new Open(rs.getObject(1, UUID.class), rs.getString(2), rs.getTimestamp(3).toInstant())).optional();
        UUID day;
        if (kind.equals("IN")) {
            if (open.isPresent()) throw new UserError("already-in", "You are already checked in since " + open.get().in().atZone(ShiftMath.IST).toLocalTime().withNano(0) + ".");
            record D(UUID id, LocalDate day, Instant end) {}
            // the duty this check-in is for: one starting within 3 hours or already running
            var duty = jdbc.sql("""
                    SELECT id, duty_date, ends_at FROM roster_entry WHERE staff_id = ? AND facility_id = ? AND status = 'ON'
                       AND starts_at <= ? AND ends_at > ? ORDER BY starts_at LIMIT 1""")
                .params(me, branch, Timestamp.from(now.plus(3, ChronoUnit.HOURS)), Timestamp.from(now))
                .query((rs, n) -> new D(rs.getObject(1, UUID.class), rs.getObject(2, LocalDate.class), rs.getTimestamp(3).toInstant())).optional();
            day = Ids.newId();
            jdbc.sql("""
                    INSERT INTO attendance_day (id, tenant_id, facility_id, staff_id, day, duty_id, in_at, expected_end, status) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'OPEN')""")
                .params(day, user.tenantId(), branch, me, duty.map(D::day).orElse(new IstClock(clock).today()), duty.map(D::id).orElse(null), Timestamp.from(now),
                    Timestamp.from(duty.map(D::end).orElse(now.plus(AttendanceMath.NO_DUTY)))).update();
            jdbc.sql("INSERT INTO attendance_tenant (tenant_id) VALUES (?) ON CONFLICT DO NOTHING").param(user.tenantId()).update();
        } else {
            var o = open.orElseThrow(() -> new UserError("not-in", "You have not checked in."));
            if (o.status().equals("FLAGGED")) throw new UserError("flagged-ask-supervisor", "Your check-out was missing and is flagged; your supervisor confirms the hours.");
            day = o.id();
            jdbc.sql("UPDATE attendance_day SET out_at = ?, status = 'CLOSED' WHERE id = ?").params(Timestamp.from(now), day).update();
        }
        try {
            jdbc.sql("""
                    INSERT INTO attendance_punch (id, tenant_id, facility_id, staff_id, attendance_id, kind, at, latitude, longitude, accuracy_m, distance_m, upload_id,
                                                  selfie, selfie_sha256) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(Ids.newId(), user.tenantId(), branch, me, day, kind, Timestamp.from(now), lat, lng, accuracy, distance, uploadId, selfie,
                    selfie == null ? null : sha256(selfie)).update();
        } catch (DuplicateKeyException e) {
            throw new UserError("already-punched", "That punch is already recorded.");
        }
        audit.record(kind.equals("IN") ? "attendance.checked_in" : "attendance.checked_out", "attendance_day", day, branch, Map.of("distance_m", distance));
        return mine(user, branch);
    }

    // ---------------------------------------------------------------- supervisors

    @Transactional(readOnly = true)
    public List<Day> forDay(CurrentUser user, UUID branch, LocalDate day) {
        Access.require(user, Permission.ROSTER_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return days("a.facility_id = ? AND a.day = ?", branch, day);
    }

    @Transactional(readOnly = true)
    public List<Day> flagged(CurrentUser user, UUID branch) {
        Access.require(user, Permission.ROSTER_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return days("a.facility_id = ? AND a.status = 'FLAGGED'", branch);
    }

    /** EC-52: the supervisor confirms when a flagged day ended; never for their own day. */
    @Transactional
    public Day confirm(CurrentUser user, UUID branch, UUID id, Confirm in) {
        Access.require(user, Permission.ROSTER_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        var d = days("a.id = ? AND a.facility_id = ?", id, branch).stream().findFirst()
            .orElseThrow(() -> new UserError("attendance-not-found", "That attendance was not found at this branch."));
        if (d.status() != Status.FLAGGED) throw new UserError("not-flagged", "Only a flagged day is confirmed by a supervisor.");
        if (myStaffId(user, branch).filter(m -> m.equals(d.staffId())).isPresent()) throw new UserError("own-attendance", "Someone else confirms your own hours.");
        if (!in.outAt().isAfter(d.inAt()) || in.outAt().isAfter(clock.instant()) || in.outAt().isAfter(d.inAt().plus(24, ChronoUnit.HOURS)))
            throw new UserError("bad-end", "The end must be after the check-in, within 24 hours and not in the future.");
        int minutes = AttendanceMath.minutes(d.inAt(), in.outAt());
        jdbc.sql("""
                UPDATE attendance_day SET out_at = ?, status = 'CONFIRMED', confirmed_minutes = ?, confirmed_at = ?, confirmed_by = ?, confirmed_name = ?, confirm_note = ?
                 WHERE id = ? AND status = 'FLAGGED'""")
            .params(Timestamp.from(in.outAt()), minutes, now(), user.userId(), StaffNames.of(user), in.note().strip(), id).update();
        audit.record("attendance.hours_confirmed", "attendance_day", id, branch, Map.of("minutes", minutes));
        return days("a.id = ?", id).getFirst();
    }

    public record Photo(byte[] bytes) {}

    @Transactional
    public Photo selfie(CurrentUser user, UUID branch, UUID punchId) {
        Access.require(user, Permission.ROSTER_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        var b = jdbc.sql("SELECT selfie FROM attendance_punch WHERE id = ? AND facility_id = ? AND selfie IS NOT NULL").params(punchId, branch)
            .query((rs, n) -> rs.getBytes(1)).optional().orElseThrow(() -> new UserError("selfie-not-found", "There is no selfie for that punch (erased after 90 days)."));
        audit.record("attendance.selfie_viewed", "attendance_punch", punchId, branch, Map.of());
        return new Photo(b);
    }

    // ---------------------------------------------------------------- the morning check (AttendanceJob)

    /** Flags open check-ins whose time has come (EC-52) and erases selfies older than 90 days. The tenant must be applied. */
    @Transactional
    public int checkTenant(UUID tenant) {
        TenantScope.apply(jdbc, tenant);
        Instant now = clock.instant();
        record O(UUID id, Instant in, Instant end) {}
        var open = jdbc.sql("SELECT id, in_at, expected_end FROM attendance_day WHERE status = 'OPEN' FOR UPDATE SKIP LOCKED")
            .query((rs, n) -> new O(rs.getObject(1, UUID.class), rs.getTimestamp(2).toInstant(), rs.getTimestamp(3).toInstant())).list();
        int flagged = 0;
        for (var o : open)
            if (!now.isBefore(AttendanceMath.flagAt(o.in(), o.end())))
                flagged += jdbc.sql("UPDATE attendance_day SET status = 'FLAGGED', flagged_at = ? WHERE id = ? AND status = 'OPEN'").params(Timestamp.from(now), o.id()).update();
        jdbc.sql("UPDATE attendance_punch SET selfie = NULL, selfie_erased_at = ? WHERE selfie IS NOT NULL AND at < ?")
            .params(Timestamp.from(now), Timestamp.from(now.minus(SELFIE_DAYS, ChronoUnit.DAYS))).update();
        jdbc.sql("UPDATE attendance_tenant SET checked_at = ? WHERE tenant_id = ?").params(Timestamp.from(now), tenant).update();
        return flagged;
    }

    // ---------------------------------------------------------------- helpers

    private List<Day> days(String where, Object... params) {
        record R(UUID id, UUID staff, String name, LocalDate day, UUID duty, String dutyText, Instant in, Instant end, Instant out, Status status, Instant flagged,
                 Integer confirmed, String cname, String note) {}
        var rows = jdbc.sql("""
                SELECT a.id, a.staff_id, m.full_name, a.day, a.duty_id, t.code, a.in_at, a.expected_end, a.out_at, a.status, a.flagged_at, a.confirmed_minutes,
                       a.confirmed_name, a.confirm_note, e.starts_at, e.ends_at
                  FROM attendance_day a JOIN staff_member m ON m.id = a.staff_id
                  LEFT JOIN roster_entry e ON e.id = a.duty_id LEFT JOIN shift_template t ON t.id = e.shift_id
                 WHERE """ + " " + where + " ORDER BY a.in_at DESC").params(params)
            .query((rs, n) -> {
                int c = rs.getInt(12);
                String duty = rs.getString(6) == null ? null : rs.getString(6) + " " + rs.getTimestamp(15).toInstant().atZone(ShiftMath.IST).toLocalTime()
                    + "–" + rs.getTimestamp(16).toInstant().atZone(ShiftMath.IST).toLocalTime();
                return new R(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getObject(4, LocalDate.class), rs.getObject(5, UUID.class),
                    duty, rs.getTimestamp(7).toInstant(), rs.getTimestamp(8).toInstant(), rs.getTimestamp(9) == null ? null : rs.getTimestamp(9).toInstant(),
                    Status.valueOf(rs.getString(10)), rs.getTimestamp(11) == null ? null : rs.getTimestamp(11).toInstant(), rs.wasNull() ? null : c, rs.getString(13),
                    rs.getString(14));
            }).list();
        List<Day> out = new ArrayList<>();
        for (var r : rows) {
            var punches = jdbc.sql("SELECT id, kind, at, distance_m, accuracy_m, selfie IS NOT NULL, selfie_erased_at IS NOT NULL FROM attendance_punch WHERE attendance_id = ? ORDER BY at")
                .param(r.id()).query((rs, n) -> new Punch(rs.getObject(1, UUID.class), rs.getString(2), rs.getTimestamp(3).toInstant(), rs.getInt(4), rs.getInt(5),
                    rs.getBoolean(6), rs.getBoolean(7))).list();
            int minutes = r.confirmed() != null ? r.confirmed() : r.out() == null ? 0 : AttendanceMath.minutes(r.in(), r.out());
            out.add(new Day(r.id(), r.staff(), r.name(), r.day(), r.duty(), r.dutyText(), r.in(), r.end(), r.out(), r.status(), r.flagged(), minutes, r.cname(), r.note(), punches));
        }
        return out;
    }

    private Optional<UUID> myStaffId(CurrentUser user, UUID branch) {
        return jdbc.sql("SELECT id FROM staff_member WHERE user_id = ? AND status = 'ACTIVE' AND ? = ANY(branch_ids)").params(user.userId(), branch)
            .query(UUID.class).optional();
    }

    private static boolean jpeg(byte[] b) { return b.length > 3 && (b[0] & 0xff) == 0xFF && (b[1] & 0xff) == 0xD8 && (b[2] & 0xff) == 0xFF; }

    private static String sha256(byte[] b) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b)); }
        catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    private static String str(BigDecimal d) { return d == null ? null : d.stripTrailingZeros().toPlainString(); }

    private Timestamp now() { return Timestamp.from(clock.instant()); }
}
