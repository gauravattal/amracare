package in.amracare.payroll;

import in.amracare.audit.AuditLog;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.identity.StaffNames;
import in.amracare.payroll.RosterDtos.*;
import in.amracare.shared.Ids;
import in.amracare.shared.IstClock;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * DEV-077 (handbook 9bb, EC-51): shifts, the duty roster and shift swaps. ROSTER_VIEW sees the branch's roster and asks
 * for or answers swaps on one's own duties; ROSTER_MANAGE plans duties, keeps shifts and approves swaps (never one of
 * the two people in it). A person's duties never overlap: every change takes a lock per person, in id order.
 */
@Service
public class Roster {
    static final int MAX_DAYS = 31;
    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final Clock clock;

    Roster(JdbcClient jdbc, AuditLog audit, Clock clock) { this.jdbc = jdbc; this.audit = audit; this.clock = clock; }

    // ---------------------------------------------------------------- shifts

    @Transactional(readOnly = true)
    public List<Shift> shifts(CurrentUser user, UUID branch) {
        Access.require(user, Permission.ROSTER_VIEW, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return jdbc.sql("SELECT * FROM shift_template WHERE facility_id = ? ORDER BY active DESC, starts_at, code").param(branch).query((rs, n) -> shift(rs)).list();
    }

    @Transactional
    public List<Shift> addShift(CurrentUser user, UUID branch, NewShift in) {
        Access.require(user, Permission.ROSTER_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        LocalTime s = LocalTime.parse(in.startsAt()), e = LocalTime.parse(in.endsAt());
        checkLength(s, e, in.breakMinutes());
        UUID id = Ids.newId();
        try {
            jdbc.sql("""
                    INSERT INTO shift_template (id, tenant_id, facility_id, code, name, starts_at, ends_at, break_minutes, created_at, created_by)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(id, user.tenantId(), branch, in.code().toUpperCase(Locale.ROOT), in.name().strip(), s, e, in.breakMinutes(), now(), user.userId()).update();
        } catch (DuplicateKeyException x) {
            throw new UserError("shift-exists", "This branch already has a shift " + in.code().toUpperCase(Locale.ROOT) + ".");
        }
        audit.record("roster.shift_added", "shift_template", id, branch, Map.of("code", in.code().toUpperCase(Locale.ROOT), "from", in.startsAt(), "to", in.endsAt()));
        return shifts(user, branch);
    }

    @Transactional
    public List<Shift> changeShift(CurrentUser user, UUID branch, UUID id, ChangeShift in) {
        Access.require(user, Permission.ROSTER_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        LocalTime s = LocalTime.parse(in.startsAt()), e = LocalTime.parse(in.endsAt());
        checkLength(s, e, in.breakMinutes());
        int n = jdbc.sql("""
                UPDATE shift_template SET name = ?, starts_at = ?, ends_at = ?, break_minutes = ?, active = ?, version = version + 1, updated_at = ?, updated_by = ?
                 WHERE id = ? AND facility_id = ? AND version = ?""")
            .params(in.name().strip(), s, e, in.breakMinutes(), in.active(), now(), user.userId(), id, branch, in.version()).update();
        if (n == 0) throw new UserError("shift-changed", "The shift was changed by someone else or is not at this branch. Look again.");
        audit.record("roster.shift_changed", "shift_template", id, branch, Map.of("from", in.startsAt(), "to", in.endsAt(), "active", in.active()));
        return shifts(user, branch);
    }

    private static void checkLength(LocalTime s, LocalTime e, int breakMinutes) {
        var t = ShiftMath.times(LocalDate.of(2026, 1, 1), s, e);
        if (ShiftMath.paidMinutes(t.start(), t.end(), breakMinutes) < 30) throw new UserError("shift-too-short", "A shift is at least 30 minutes after its break.");
    }

    // ---------------------------------------------------------------- the roster

    @Transactional(readOnly = true)
    public List<Staff> staff(CurrentUser user, UUID branch) {
        Access.require(user, Permission.ROSTER_VIEW, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return jdbc.sql("SELECT id, full_name, roles, user_id FROM staff_member WHERE status = 'ACTIVE' AND ? = ANY(branch_ids) ORDER BY full_name").param(branch)
            .query((rs, n) -> new Staff(rs.getObject(1, UUID.class), rs.getString(2), List.of((String[]) rs.getArray(3).getArray()), rs.getString(4).equals(user.userId())))
            .list();
    }

    @Transactional(readOnly = true)
    public List<Duty> roster(CurrentUser user, UUID branch, LocalDate from, LocalDate to, boolean mine) {
        Access.require(user, Permission.ROSTER_VIEW, branch);
        TenantScope.apply(jdbc, user.tenantId());
        if (to.isBefore(from) || ChronoUnit.DAYS.between(from, to) >= MAX_DAYS) throw new UserError("bad-range", "Choose up to " + MAX_DAYS + " days.");
        UUID me = mine ? myStaffId(user, branch).orElse(null) : null;
        if (mine && me == null) return List.of();
        return duties("e.facility_id = ? AND e.status = 'ON' AND e.duty_date BETWEEN ? AND ?" + (mine ? " AND e.staff_id = ?" : ""),
            mine ? new Object[] {branch, from, to, me} : new Object[] {branch, from, to});
    }

    /** Adds duties together, all or none: each person active at the branch, each shift active here, no day in the past, no overlap. */
    @Transactional
    public List<Duty> addDuties(CurrentUser user, UUID branch, NewDuties in) {
        Access.require(user, Permission.ROSTER_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        LocalDate today = new IstClock(clock).today();
        lock(in.duties().stream().map(NewDuty::staffId).toList());
        List<UUID> made = new ArrayList<>();
        for (var d : in.duties()) {
            if (d.dutyDate().isBefore(today)) throw new UserError("duty-in-past", "A duty on " + d.dutyDate() + " is in the past.");
            String name = activeHere(d.staffId(), branch);
            record S(LocalTime start, LocalTime end, int brk, boolean active, String code) {}
            var s = jdbc.sql("SELECT starts_at, ends_at, break_minutes, active, code FROM shift_template WHERE id = ? AND facility_id = ?").params(d.shiftId(), branch)
                .query((rs, n) -> new S(rs.getObject(1, LocalTime.class), rs.getObject(2, LocalTime.class), rs.getInt(3), rs.getBoolean(4), rs.getString(5))).optional()
                .orElseThrow(() -> new UserError("shift-not-found", "That shift is not at this branch."));
            if (!s.active()) throw new UserError("shift-inactive", "Shift " + s.code() + " is switched off.");
            var t = ShiftMath.times(d.dutyDate(), s.start(), s.end());
            refuseOverlap(d.staffId(), name, t.start(), t.end(), Set.of());
            UUID id = Ids.newId();
            insert(id, user, branch, d.staffId(), d.dutyDate(), d.shiftId(), t, s.brk(), blank(d.unit()), blank(d.note()), null);
            made.add(id);
        }
        audit.record("roster.duties_added", "roster_entry", made.get(0), branch, Map.of("count", made.size()));
        List<Duty> out = new ArrayList<>();
        for (UUID id : made) out.add(duty(id, branch));
        return out;
    }

    @Transactional
    public Duty cancelDuty(CurrentUser user, UUID branch, UUID id, CancelDuty in) {
        Access.require(user, Permission.ROSTER_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        var d = duty(id, branch);
        if (!d.status().equals("ON")) throw new UserError("duty-cancelled", "That duty is already cancelled.");
        if (jdbc.sql("SELECT count(*) FROM shift_swap WHERE (from_entry_id = ? OR to_entry_id = ?) AND status IN ('ASKED', 'ACCEPTED')").params(id, id).query(Long.class).single() > 0)
            throw new UserError("swap-open", "A swap is waiting on this duty. Decide it first.");
        cancel(user, id, in.reason().strip());
        audit.record("roster.duty_cancelled", "roster_entry", id, branch, Map.of("reason", in.reason().strip()));
        return duty(id, branch);
    }

    // ---------------------------------------------------------------- swaps

    @Transactional(readOnly = true)
    public List<Swap> swaps(CurrentUser user, UUID branch) {
        Access.require(user, Permission.ROSTER_VIEW, branch);
        TenantScope.apply(jdbc, user.tenantId());
        boolean manager = Access.can(user, Permission.ROSTER_MANAGE, branch);
        UUID me = myStaffId(user, branch).orElse(null);
        Instant since = clock.instant().minus(30, ChronoUnit.DAYS);
        var ids = jdbc.sql("""
                SELECT id FROM shift_swap WHERE facility_id = ? AND (status IN ('ASKED', 'ACCEPTED') OR asked_at > ?)
                   AND (? OR from_staff_id = ? OR to_staff_id = ?) ORDER BY asked_at DESC LIMIT 200""")
            .params(branch, Timestamp.from(since), manager, me, me).query(UUID.class).list();
        List<Swap> out = new ArrayList<>();
        for (UUID id : ids) out.add(swap(user, branch, id));
        return out;
    }

    @Transactional
    public Swap ask(CurrentUser user, UUID branch, NewSwap in) {
        Access.require(user, Permission.ROSTER_VIEW, branch);
        TenantScope.apply(jdbc, user.tenantId());
        UUID me = myStaffId(user, branch).orElseThrow(() -> new UserError("not-on-roster", "You are not on this branch's staff list."));
        var from = duty(in.fromDutyId(), branch);
        if (!from.staffId().equals(me)) throw new UserError("not-your-duty", "You can ask to swap only your own duty.");
        future(from);
        if (in.toStaffId().equals(me)) throw new UserError("swap-self", "Choose a colleague.");
        activeHere(in.toStaffId(), branch);
        if (in.toDutyId() != null) {
            var to = duty(in.toDutyId(), branch);
            if (!to.staffId().equals(in.toStaffId())) throw new UserError("not-their-duty", "That duty is not the colleague's.");
            future(to);
        }
        UUID id = Ids.newId();
        try {
            jdbc.sql("""
                    INSERT INTO shift_swap (id, tenant_id, facility_id, from_entry_id, from_staff_id, to_staff_id, to_entry_id, reason, status, asked_at, asked_by)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'ASKED', ?, ?)""")
                .params(id, user.tenantId(), branch, in.fromDutyId(), me, in.toStaffId(), in.toDutyId(), in.reason().strip(), now(), user.userId()).update();
        } catch (DuplicateKeyException x) {
            throw new UserError("swap-open", "A swap is already waiting on this duty.");
        }
        audit.record("roster.swap_asked", "shift_swap", id, branch, Map.of("kind", in.toDutyId() == null ? "give" : "exchange"));
        return swap(user, branch, id);
    }

    @Transactional
    public Swap answer(CurrentUser user, UUID branch, UUID id, boolean accept) {
        Access.require(user, Permission.ROSTER_VIEW, branch);
        TenantScope.apply(jdbc, user.tenantId());
        var s = head(id, branch, true);
        UUID me = myStaffId(user, branch).orElse(null);
        if (!s.toStaff().equals(me)) throw new UserError("not-asked", "This swap was not asked of you.");
        if (s.status() != SwapStatus.ASKED) throw new UserError("swap-decided", "This swap is no longer waiting for an answer.");
        jdbc.sql("UPDATE shift_swap SET status = ?, answered_at = ?, answered_by = ? WHERE id = ?")
            .params(accept ? "ACCEPTED" : "DECLINED", now(), user.userId(), id).update();
        audit.record(accept ? "roster.swap_accepted" : "roster.swap_declined", "shift_swap", id, branch, Map.of());
        return swap(user, branch, id);
    }

    @Transactional
    public Swap withdraw(CurrentUser user, UUID branch, UUID id) {
        Access.require(user, Permission.ROSTER_VIEW, branch);
        TenantScope.apply(jdbc, user.tenantId());
        var s = head(id, branch, true);
        if (!s.askedBy().equals(user.userId())) throw new UserError("not-yours", "Only the person who asked can withdraw a swap.");
        if (s.status() != SwapStatus.ASKED && s.status() != SwapStatus.ACCEPTED) throw new UserError("swap-decided", "This swap is already decided.");
        jdbc.sql("UPDATE shift_swap SET status = 'WITHDRAWN', decided_at = ? WHERE id = ?").params(now(), id).update();
        audit.record("roster.swap_withdrawn", "shift_swap", id, branch, Map.of());
        return swap(user, branch, id);
    }

    /** Approves an accepted swap: the duties involved are cancelled and the new ones written, with no overlap for either person. */
    @Transactional
    public Swap decide(CurrentUser user, UUID branch, UUID id, boolean approve, Decision in) {
        Access.require(user, Permission.ROSTER_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        var s = head(id, branch, false);
        lock(List.of(s.fromStaff(), s.toStaff()));
        s = head(id, branch, true);
        if (user.userId().equals(s.askedBy()) || user.userId().equals(s.answeredBy()))
            throw new UserError("same-person", "Someone other than the two people swapping decides.");
        if (s.status() != SwapStatus.ACCEPTED) throw new UserError("swap-not-accepted", "The colleague has not accepted this swap.");
        if (!approve) {
            jdbc.sql("UPDATE shift_swap SET status = 'REJECTED', decided_at = ?, decided_by = ?, decided_name = ?, decision_note = ? WHERE id = ?")
                .params(now(), user.userId(), StaffNames.of(user), blank(in.note()), id).update();
            audit.record("roster.swap_rejected", "shift_swap", id, branch, Map.of());
            return swap(user, branch, id);
        }
        var from = duty(s.fromEntry(), branch);
        var to = s.toEntry() == null ? null : duty(s.toEntry(), branch);
        for (var d : to == null ? List.of(from) : List.of(from, to)) {
            if (!d.status().equals("ON")) throw new UserError("duty-cancelled", "A duty in this swap was cancelled.");
            future(d);
        }
        Set<UUID> leaving = to == null ? Set.of(from.id()) : Set.of(from.id(), to.id());
        String reason = "Swapped";
        cancel(user, from.id(), reason);
        if (to != null) cancel(user, to.id(), reason);
        jdbc.sql("UPDATE shift_swap SET status = 'APPROVED', decided_at = ?, decided_by = ?, decided_name = ?, decision_note = ? WHERE id = ?")
            .params(now(), user.userId(), StaffNames.of(user), blank(in.note()), id).update();
        String toName = activeHere(s.toStaff(), branch);
        refuseOverlap(s.toStaff(), toName, from.startsAt(), from.endsAt(), leaving);
        insert(Ids.newId(), user, branch, s.toStaff(), from.dutyDate(), from.shiftId(), new ShiftMath.Times(from.startsAt(), from.endsAt()), from.breakMinutes(),
            from.unit(), from.note(), id);
        if (to != null) {
            String fromName = activeHere(s.fromStaff(), branch);
            refuseOverlap(s.fromStaff(), fromName, to.startsAt(), to.endsAt(), leaving);
            insert(Ids.newId(), user, branch, s.fromStaff(), to.dutyDate(), to.shiftId(), new ShiftMath.Times(to.startsAt(), to.endsAt()), to.breakMinutes(),
                to.unit(), to.note(), id);
        }
        audit.record("roster.swap_approved", "shift_swap", id, branch, Map.of("kind", to == null ? "give" : "exchange"));
        return swap(user, branch, id);
    }

    // ---------------------------------------------------------------- helpers

    record Head(UUID id, UUID fromEntry, UUID fromStaff, UUID toStaff, UUID toEntry, SwapStatus status, String askedBy, String answeredBy) {}

    private Head head(UUID id, UUID branch, boolean forUpdate) {
        return jdbc.sql("SELECT id, from_entry_id, from_staff_id, to_staff_id, to_entry_id, status, asked_by, answered_by FROM shift_swap WHERE id = ? AND facility_id = ?"
                + (forUpdate ? " FOR UPDATE" : "")).params(id, branch)
            .query((rs, n) -> new Head(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class), rs.getObject(4, UUID.class),
                rs.getObject(5, UUID.class), SwapStatus.valueOf(rs.getString(6)), rs.getString(7), rs.getString(8))).optional()
            .orElseThrow(() -> new UserError("swap-not-found", "That swap was not found at this branch."));
    }

    private Swap swap(CurrentUser user, UUID branch, UUID id) {
        record R(UUID from, UUID toStaff, String toName, UUID to, String reason, SwapStatus status, Instant asked, Instant decided, String decidedName,
                 String note, String askedBy, String answeredBy) {}
        var r = jdbc.sql("""
                SELECT s.from_entry_id, s.to_staff_id, m.full_name, s.to_entry_id, s.reason, s.status, s.asked_at, s.decided_at, s.decided_name, s.decision_note,
                       s.asked_by, s.answered_by
                  FROM shift_swap s JOIN staff_member m ON m.id = s.to_staff_id WHERE s.id = ?""").param(id)
            .query((rs, n) -> new R(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getObject(4, UUID.class), rs.getString(5),
                SwapStatus.valueOf(rs.getString(6)), rs.getTimestamp(7).toInstant(), rs.getTimestamp(8) == null ? null : rs.getTimestamp(8).toInstant(),
                rs.getString(9), rs.getString(10), rs.getString(11), rs.getString(12))).single();
        UUID me = myStaffId(user, branch).orElse(null);
        boolean open = r.status() == SwapStatus.ASKED || r.status() == SwapStatus.ACCEPTED;
        boolean canDecide = r.status() == SwapStatus.ACCEPTED && Access.can(user, Permission.ROSTER_MANAGE, branch)
            && !user.userId().equals(r.askedBy()) && !user.userId().equals(r.answeredBy());
        return new Swap(id, duty(r.from(), branch), r.toStaff(), r.toName(), r.to() == null ? null : duty(r.to(), branch), r.reason(), r.status(), r.asked(),
            r.decided(), r.decidedName(), r.note(), r.status() == SwapStatus.ASKED && r.toStaff().equals(me), canDecide,
            open && user.userId().equals(r.askedBy()));
    }

    private Optional<UUID> myStaffId(CurrentUser user, UUID branch) {
        return jdbc.sql("SELECT id FROM staff_member WHERE user_id = ? AND status = 'ACTIVE' AND ? = ANY(branch_ids)").params(user.userId(), branch)
            .query(UUID.class).optional();
    }

    private String activeHere(UUID staff, UUID branch) {
        return jdbc.sql("SELECT full_name FROM staff_member WHERE id = ? AND status = 'ACTIVE' AND ? = ANY(branch_ids)").params(staff, branch)
            .query(String.class).optional().orElseThrow(() -> new UserError("staff-not-here", "That person is not active staff at this branch."));
    }

    /** One lock per person, taken in id order so two changes never wait on each other. */
    private void lock(Collection<UUID> staff) {
        for (UUID s : new TreeSet<>(staff))
            jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(?, 77))").param("roster:" + s).query((rs, n) -> 1).single();
    }

    private void refuseOverlap(UUID staff, String name, Instant start, Instant end, Set<UUID> ignoring) {
        var clash = jdbc.sql("""
                SELECT e.id, t.code, e.duty_date FROM roster_entry e JOIN shift_template t ON t.id = e.shift_id
                 WHERE e.staff_id = ? AND e.status = 'ON' AND e.starts_at < ? AND e.ends_at > ? ORDER BY e.starts_at LIMIT 5""")
            .params(staff, Timestamp.from(end), Timestamp.from(start))
            .query((rs, n) -> new Object[] {rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, LocalDate.class)}).list().stream()
            .filter(c -> !ignoring.contains((UUID) c[0])).findFirst();
        if (clash.isPresent())
            throw new UserError("roster-overlap", name + " already has shift " + clash.get()[1] + " on " + clash.get()[2] + " at that time.");
    }

    private void insert(UUID id, CurrentUser user, UUID branch, UUID staff, LocalDate day, UUID shift, ShiftMath.Times t, int brk, String unit, String note, UUID swap) {
        jdbc.sql("""
                INSERT INTO roster_entry (id, tenant_id, facility_id, staff_id, duty_date, shift_id, starts_at, ends_at, break_minutes, unit, note, source, swap_id, status,
                                          created_at, created_by, created_name) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'ON', ?, ?, ?)""")
            .params(id, user.tenantId(), branch, staff, day, shift, Timestamp.from(t.start()), Timestamp.from(t.end()), brk, unit, note, swap == null ? "PLAN" : "SWAP",
                swap, now(), user.userId(), StaffNames.of(user)).update();
    }

    private void cancel(CurrentUser user, UUID id, String reason) {
        jdbc.sql("UPDATE roster_entry SET status = 'CANCELLED', cancelled_at = ?, cancelled_by = ?, cancel_reason = ? WHERE id = ? AND status = 'ON'")
            .params(now(), user.userId(), reason, id).update();
    }

    private void future(Duty d) {
        if (!d.startsAt().isAfter(clock.instant())) throw new UserError("duty-started", "The duty on " + d.dutyDate() + " has already started.");
    }

    private Duty duty(UUID id, UUID branch) {
        return duties("e.id = ? AND e.facility_id = ?", id, branch).stream().findFirst()
            .orElseThrow(() -> new UserError("duty-not-found", "That duty was not found at this branch."));
    }

    private List<Duty> duties(String where, Object... params) {
        return jdbc.sql("""
                SELECT e.*, m.full_name, t.code, t.name AS shift_name FROM roster_entry e JOIN staff_member m ON m.id = e.staff_id JOIN shift_template t ON t.id = e.shift_id
                 WHERE """ + " " + where + " ORDER BY e.duty_date, m.full_name, e.starts_at").params(params).query((rs, n) -> duty(rs)).list();
    }

    private static Duty duty(ResultSet rs) throws SQLException {
        Instant s = rs.getTimestamp("starts_at").toInstant(), e = rs.getTimestamp("ends_at").toInstant();
        int brk = rs.getInt("break_minutes");
        LocalDate day = rs.getObject("duty_date", LocalDate.class);
        var by = ShiftMath.minutesByDate(s, e).entrySet().stream().map(x -> new DayMinutes(x.getKey(), x.getValue())).toList();
        return new Duty(rs.getObject("id", UUID.class), rs.getObject("staff_id", UUID.class), rs.getString("full_name"), day, rs.getObject("shift_id", UUID.class),
            rs.getString("code"), rs.getString("shift_name"), s, e, !e.atZone(ShiftMath.IST).toLocalDate().equals(day), brk, ShiftMath.paidMinutes(s, e, brk), by,
            rs.getString("unit"), rs.getString("note"), rs.getString("source"), rs.getString("status"));
    }

    private static Shift shift(ResultSet rs) throws SQLException {
        LocalTime s = rs.getObject("starts_at", LocalTime.class), e = rs.getObject("ends_at", LocalTime.class);
        var t = ShiftMath.times(LocalDate.of(2026, 1, 1), s, e);
        return new Shift(rs.getObject("id", UUID.class), rs.getString("code"), rs.getString("name"), s.toString(), e.toString(), rs.getInt("break_minutes"),
            ShiftMath.overnight(s, e), ShiftMath.paidMinutes(t.start(), t.end(), rs.getInt("break_minutes")), rs.getBoolean("active"), rs.getInt("version"));
    }

    private Timestamp now() { return Timestamp.from(clock.instant()); }

    private static String blank(String s) { return s == null || s.isBlank() ? null : s.strip(); }
}
