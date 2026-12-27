package in.amracare.opd;

import in.amracare.audit.AuditLog;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.opd.ScheduleDtos.*;
import in.amracare.opd.SessionCalendar.Kind;
import in.amracare.opd.SessionCalendar.Status;
import in.amracare.shared.Ids;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;

/**
 * DEV-025: doctors, their weekly timetable per branch, leave and one-day changes, and the sessions and slots that
 * follow (handbook 9h). Reading needs SCHEDULE_READ, changing SCHEDULE_MANAGE, both checked here at the branch the
 * thing belongs to (a doctor and doctor-wide leave: the working branch). Nothing is deleted: rules end, exceptions are
 * undone. Every change is audited. Past days cannot be changed.
 */
@Service
public class Schedules {
    static final int MAX_DAYS = 31;
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    private final JdbcClient jdbc;
    private final AuditLog audit;

    Schedules(JdbcClient jdbc, AuditLog audit) { this.jdbc = jdbc; this.audit = audit; }

    static LocalDate today() { return LocalDate.now(IST); }

    // ================================================================ doctors

    @Transactional(readOnly = true)
    public List<Doctor> doctors(CurrentUser user, UUID branch, boolean includeInactive) {
        // DEV-075: the billing desk names the doctor who earns a charge line; payout rules are kept by PAYOUT_MANAGE
        if (!Access.can(user, Permission.BILL_CREATE, branch) && !Access.can(user, Permission.PAYOUT_MANAGE, branch))
            Access.require(user, Permission.SCHEDULE_READ, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return jdbc.sql("SELECT * FROM doctor WHERE (active OR :all) ORDER BY active DESC, full_name")
            .param("all", includeInactive).query((rs, n) -> doctor(rs)).list();
    }

    @Transactional
    public Doctor addDoctor(CurrentUser user, UUID branch, NewDoctor in) {
        Access.require(user, Permission.SCHEDULE_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        UUID id = Ids.newId();
        jdbc.sql("""
            INSERT INTO doctor (id, tenant_id, full_name, specialty, qualification, registration_number, slot_minutes, department_id)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)""")
            .params(id, user.tenantId(), clean(in.fullName()), clean(in.specialty()), blankToNull(in.qualification()),
                blankToNull(in.registrationNumber()), in.slotMinutes() == null ? 10 : in.slotMinutes(), department(in.departmentId()))
            .update();
        audit.record("schedule.doctor.added", "doctor", id, branch, Map.of("name", clean(in.fullName())));
        return doctor(id);
    }

    @Transactional
    public Doctor updateDoctor(CurrentUser user, UUID branch, UUID id, DoctorUpdate in) {
        Access.require(user, Permission.SCHEDULE_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        Doctor before = doctor(id);
        int n = jdbc.sql("""
            UPDATE doctor SET full_name = ?, specialty = ?, qualification = ?, registration_number = ?, slot_minutes = ?,
                   active = ?, department_id = ?, updated_at = now(), version = version + 1 WHERE id = ? AND version = ?""")
            .params(clean(in.fullName()), clean(in.specialty()), blankToNull(in.qualification()),
                blankToNull(in.registrationNumber()), in.slotMinutes(), in.active(), department(in.departmentId()), id, in.version())
            .update();
        if (n == 0) throw new UserError("changed-by-someone-else", "Someone else changed this just now. Reload and try again.");
        audit.record(before.active() && !in.active() ? "schedule.doctor.deactivated" : "schedule.doctor.updated",
            "doctor", id, branch, Map.of("name", clean(in.fullName())));
        return doctor(id);
    }

    // ================================================================ weekly timetable

    @Transactional(readOnly = true)
    public List<ScheduleDtos.Rule> rules(CurrentUser user, UUID branch, UUID doctorId) {
        Access.require(user, Permission.SCHEDULE_READ, branch);
        TenantScope.apply(jdbc, user.tenantId());
        doctor(doctorId);
        LocalDate today = today();
        return jdbc.sql("""
            SELECT r.*, f.name AS facility_name FROM schedule_rule r JOIN facility f ON f.id = r.facility_id
             WHERE r.doctor_id = ? AND (r.valid_to IS NULL OR r.valid_to >= r.valid_from)
             ORDER BY (r.valid_to IS NOT NULL AND r.valid_to < ?), r.weekday, r.start_time""")
            .params(doctorId, today).query((rs, n) -> ruleView(rs, today)).list();
    }

    @Transactional
    public ScheduleDtos.Rule addRule(CurrentUser user, NewRule in) {
        Access.require(user, Permission.SCHEDULE_MANAGE, in.facilityId());
        TenantScope.apply(jdbc, user.tenantId());
        Doctor d = doctor(in.doctorId());
        if (!d.active()) throw new UserError("doctor-inactive", "This doctor is not active.");
        LocalDate from = in.validFrom() == null ? today() : in.validFrom();
        notPast(from);
        int slot = in.slotMinutes() == null ? d.slotMinutes() : in.slotMinutes();
        var candidate = new SessionCalendar.Rule(Ids.newId(), d.id(), in.facilityId(), in.weekday(), in.start(), in.end(),
            slot, in.maxPatients(), blankToNull(in.room()), from, null);
        checkRuleFits(candidate, null);
        insertRule(user, candidate);
        audit.record("schedule.rule.added", "doctor", d.id(), in.facilityId(), ruleDetails(candidate));
        return rule(candidate.id());
    }

    /** New hours from a date on. A rule not yet started is changed in place; otherwise it ends and a new one starts. */
    @Transactional
    public ScheduleDtos.Rule changeRule(CurrentUser user, UUID ruleId, RuleChange in) {
        TenantScope.apply(jdbc, user.tenantId());
        SessionCalendar.Rule old = calendarRule(ruleId);
        Access.require(user, Permission.SCHEDULE_MANAGE, old.facilityId());
        notPast(in.fromDate());
        if (old.validTo() != null && in.fromDate().isAfter(old.validTo()))
            throw new UserError("rule-ended", "This timetable has already ended by then.");
        var fresh = new SessionCalendar.Rule(Ids.newId(), old.doctorId(), old.facilityId(), old.weekday(), in.start(), in.end(),
            in.slotMinutes(), in.maxPatients(), blankToNull(in.room()),
            in.fromDate().isBefore(old.validFrom()) ? old.validFrom() : in.fromDate(), old.validTo());
        checkRuleFits(fresh, old.id());
        if (!in.fromDate().isAfter(old.validFrom())) {
            jdbc.sql("""
                UPDATE schedule_rule SET start_time = ?, end_time = ?, slot_minutes = ?, max_patients = ?, room = ?,
                       version = version + 1 WHERE id = ?""")
                .params(in.start(), in.end(), in.slotMinutes(), in.maxPatients(), blankToNull(in.room()), old.id()).update();
            fresh = new SessionCalendar.Rule(old.id(), fresh.doctorId(), fresh.facilityId(), fresh.weekday(), fresh.start(),
                fresh.end(), fresh.slotMinutes(), fresh.maxPatients(), fresh.room(), old.validFrom(), old.validTo());
        } else {
            endRuleAt(user, old.id(), in.fromDate().minusDays(1));
            insertRule(user, fresh);
        }
        var details = ruleDetails(fresh);
        details.put("replaces", old.id().toString());
        audit.record("schedule.rule.changed", "doctor", old.doctorId(), old.facilityId(), details);
        return rule(fresh.id());
    }

    @Transactional
    public ScheduleDtos.Rule endRule(CurrentUser user, UUID ruleId, RuleEnd in) {
        TenantScope.apply(jdbc, user.tenantId());
        SessionCalendar.Rule r = calendarRule(ruleId);
        Access.require(user, Permission.SCHEDULE_MANAGE, r.facilityId());
        notPast(in.fromDate());
        if (r.validTo() != null && in.fromDate().isAfter(r.validTo()))
            throw new UserError("rule-ended", "This timetable has already ended by then.");
        LocalDate last = in.fromDate().minusDays(1);
        if (last.isBefore(r.validFrom().minusDays(1))) last = r.validFrom().minusDays(1);
        endRuleAt(user, ruleId, last);
        audit.record("schedule.rule.ended", "doctor", r.doctorId(), r.facilityId(),
            Map.of("rule", ruleId.toString(), "firstDayOff", in.fromDate().toString()));
        return rule(ruleId);
    }

    // ================================================================ exceptions

    @Transactional(readOnly = true)
    public List<ScheduleException> exceptions(CurrentUser user, UUID branch, UUID doctorId, LocalDate from, LocalDate to) {
        Access.require(user, Permission.SCHEDULE_READ, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return jdbc.sql("""
            SELECT e.*, f.name AS facility_name FROM schedule_exception e LEFT JOIN facility f ON f.id = e.facility_id
             WHERE e.doctor_id = ? AND e.to_date >= ? AND e.from_date <= ?
             ORDER BY e.undone_at NULLS FIRST, e.from_date, e.start_time NULLS FIRST""")
            .params(doctorId, from, to).query((rs, n) -> exceptionView(rs, null)).list();
    }

    @Transactional
    public ScheduleException addLeave(CurrentUser user, UUID branch, UUID doctorId, Leave in) {
        Access.require(user, Permission.SCHEDULE_MANAGE, in.facilityId() != null ? in.facilityId() : branch);
        TenantScope.apply(jdbc, user.tenantId());
        doctor(doctorId);
        if (in.toDate().isBefore(in.fromDate())) throw new UserError("dates-reversed", "The last day is before the first day.");
        notPast(in.toDate());
        if (in.toDate().isAfter(in.fromDate().plusDays(366))) throw new UserError("leave-too-long", "Leave can be at most a year at a time.");
        boolean overlapping = jdbc.sql("""
            SELECT count(*) FROM schedule_exception WHERE doctor_id = ? AND kind = 'LEAVE' AND undone_at IS NULL
               AND from_date <= ? AND to_date >= ? AND (facility_id IS NULL OR ?::uuid IS NULL OR facility_id = ?::uuid)""")
            .params(doctorId, in.toDate(), in.fromDate(), in.facilityId(), in.facilityId()).query(Integer.class).single() > 0;
        if (overlapping) throw new UserError("leave-overlaps", "There is already leave on some of these days. Change or undo that first.");
        int affected = (int) sessionsOf(doctorId, in.fromDate(), in.toDate()).stream()
            .filter(s -> s.status() == Status.OPEN && (in.facilityId() == null || in.facilityId().equals(s.facilityId()))).count();
        UUID id = insertException(user, doctorId, Kind.LEAVE, in.facilityId(), null, in.fromDate(), in.toDate(), null, null, null, null, null, in.reason());
        audit.record("schedule.leave.added", "doctor", doctorId, in.facilityId() != null ? in.facilityId() : branch,
            Map.of("from", in.fromDate().toString(), "to", in.toDate().toString(), "sessionsAffected", affected, "reason", clean(in.reason())));
        return exception(id, affected);
    }

    @Transactional
    public ScheduleException cancelSession(CurrentUser user, SessionOff in) {
        TenantScope.apply(jdbc, user.tenantId());
        SessionCalendar.Rule r = calendarRule(in.ruleId());
        Access.require(user, Permission.SCHEDULE_MANAGE, r.facilityId());
        requireOpenRuleSession(r, in.date());
        UUID id = insertException(user, r.doctorId(), Kind.CANCEL, r.facilityId(), r.id(), in.date(), in.date(), null, null, null, null, null, in.reason());
        audit.record("schedule.session.cancelled", "doctor", r.doctorId(), r.facilityId(),
            Map.of("rule", r.id().toString(), "date", in.date().toString(), "reason", clean(in.reason())));
        return exception(id, 1);
    }

    @Transactional
    public ScheduleException changeSession(CurrentUser user, SessionHours in) {
        TenantScope.apply(jdbc, user.tenantId());
        SessionCalendar.Rule r = calendarRule(in.ruleId());
        Access.require(user, Permission.SCHEDULE_MANAGE, r.facilityId());
        requireOpenRuleSession(r, in.date());
        int slot = in.slotMinutes() == null ? r.slotMinutes() : in.slotMinutes();
        checkSessionFits(r.doctorId(), in.date(), in.start(), in.end(), "R:" + r.id() + ":" + in.date());
        UUID id = insertException(user, r.doctorId(), Kind.CHANGE, r.facilityId(), r.id(), in.date(), in.date(), in.start(), in.end(),
            slot, in.maxPatients(), blankToNull(in.room()), in.reason());
        audit.record("schedule.session.changed", "doctor", r.doctorId(), r.facilityId(),
            Map.of("rule", r.id().toString(), "date", in.date().toString(), "start", in.start().toString(),
                "end", in.end().toString(), "reason", clean(in.reason())));
        return exception(id, 1);
    }

    @Transactional
    public ScheduleException extraSession(CurrentUser user, ExtraSession in) {
        Access.require(user, Permission.SCHEDULE_MANAGE, in.facilityId());
        TenantScope.apply(jdbc, user.tenantId());
        Doctor d = doctor(in.doctorId());
        if (!d.active()) throw new UserError("doctor-inactive", "This doctor is not active.");
        notPast(in.date());
        if (in.start().equals(in.end())) throw new UserError("session-empty", "The session must have some length.");
        boolean onLeave = jdbc.sql("""
            SELECT count(*) FROM schedule_exception WHERE doctor_id = ? AND kind = 'LEAVE' AND undone_at IS NULL
               AND from_date <= ? AND to_date >= ? AND (facility_id IS NULL OR facility_id = ?)""")
            .params(d.id(), in.date(), in.date(), in.facilityId()).query(Integer.class).single() > 0;
        if (onLeave) throw new UserError("doctor-on-leave", "The doctor is on leave that day.");
        checkSessionFits(d.id(), in.date(), in.start(), in.end(), null);
        int slot = in.slotMinutes() == null ? d.slotMinutes() : in.slotMinutes();
        UUID id = insertException(user, d.id(), Kind.EXTRA, in.facilityId(), null, in.date(), in.date(), in.start(), in.end(),
            slot, in.maxPatients(), blankToNull(in.room()), in.reason());
        audit.record("schedule.session.extra", "doctor", d.id(), in.facilityId(),
            Map.of("date", in.date().toString(), "start", in.start().toString(), "end", in.end().toString(), "reason", clean(in.reason())));
        return exception(id, 0);
    }

    /** Undo leave or a one-day change. Undoing an extra session takes it away again. */
    @Transactional
    public ScheduleException undo(CurrentUser user, UUID branch, UUID exceptionId, Undo in) {
        TenantScope.apply(jdbc, user.tenantId());
        ScheduleException e = exception(exceptionId, null);
        Access.require(user, Permission.SCHEDULE_MANAGE, e.facilityId() != null ? e.facilityId() : branch);
        if (e.undoneAt() != null) throw new UserError("already-undone", "This was already undone.");
        notPast(e.toDate());
        if (e.kind() == Kind.LEAVE) {
            // undoing leave brings back sessions that may since have been replaced by extra ones: check they still fit
            for (var s : sessionsOf(e.doctorId(), e.fromDate().minusDays(1), e.toDate()))
                if (s.status() == Status.ON_LEAVE && e.id().equals(s.exceptionId()) && !s.date().isBefore(today()))
                    checkSessionFits(e.doctorId(), s.date(), s.start().toLocalTime(), s.end().toLocalTime(), s.key(), e.id());
        }
        jdbc.sql("UPDATE schedule_exception SET undone_at = now(), undone_by = ?, undo_reason = ?, version = version + 1 WHERE id = ?")
            .params(user.userId(), clean(in.reason()), exceptionId).update();
        audit.record("schedule.exception.undone", "doctor", e.doctorId(), e.facilityId() != null ? e.facilityId() : branch,
            Map.of("exception", exceptionId.toString(), "kind", e.kind().name(), "reason", clean(in.reason())));
        return exception(exceptionId, null);
    }

    // ================================================================ sessions and slots

    /**
     * Sessions from {@code from} for {@code days} days (1–31) at one branch, or at all the user's branches when
     * {@code facility} is null; one doctor or all. Each open session lists its slot times.
     */
    @Transactional(readOnly = true)
    public List<ScheduleDtos.Session> sessions(CurrentUser user, UUID facility, UUID doctorId, LocalDate from, int days) {
        if (days < 1 || days > MAX_DAYS) throw new UserError("days-out-of-range", "Ask for 1 to " + MAX_DAYS + " days.");
        Set<UUID> branches = facility != null ? Set.of(facility) : Set.copyOf(user.facilityIds());
        for (UUID b : branches) Access.require(user, Permission.SCHEDULE_READ, b);
        return sessionsInScope(user.tenantId(), branches, doctorId, from, days);
    }

    /**
     * The sessions of these branches, without a signed-in user (DEV-028 waiting-room display; the caller has already
     * decided what may be seen). Applies the hospital's TenantScope.
     */
    List<ScheduleDtos.Session> sessionsInScope(UUID tenantId, Set<UUID> branches, UUID doctorId, LocalDate from, int days) {
        TenantScope.apply(jdbc, tenantId);
        LocalDate to = from.plusDays(days - 1);
        List<SessionCalendar.Rule> rules = jdbc.sql("""
            SELECT * FROM schedule_rule WHERE (CAST(:doctor AS uuid) IS NULL OR doctor_id = :doctor)
               AND valid_from <= :to AND (valid_to IS NULL OR valid_to >= :from)""")
            .param("doctor", doctorId).param("from", from).param("to", to)
            .query((rs, n) -> calendarRule(rs)).list().stream()
            .filter(r -> branches.contains(r.facilityId())).toList();
        List<SessionCalendar.Exception> xs = jdbc.sql("""
            SELECT * FROM schedule_exception WHERE undone_at IS NULL AND (CAST(:doctor AS uuid) IS NULL OR doctor_id = :doctor)
               AND from_date <= :to AND to_date >= :from""")
            .param("doctor", doctorId).param("from", from).param("to", to)
            .query((rs, n) -> calendarException(rs)).list().stream()
            .filter(x -> x.kind() != Kind.EXTRA || branches.contains(x.facilityId())).toList();
        Map<UUID, Doctor> doctors = jdbc.sql("SELECT * FROM doctor").query((rs, n) -> doctor(rs)).list().stream()
            .collect(Collectors.toMap(Doctor::id, d -> d));
        Map<UUID, String> facilities = facilityNames();
        return SessionCalendar.expand(rules, xs, from, to).stream()
            .filter(s -> doctors.containsKey(s.doctorId()))
            .map(s -> {
                Doctor d = doctors.get(s.doctorId());
                return new ScheduleDtos.Session(s.key(), s.date(), d.id(), d.fullName(), d.specialty(), s.facilityId(),
                    facilities.getOrDefault(s.facilityId(), ""), s.start(), s.end(), s.slotMinutes(), s.maxPatients(), s.room(),
                    s.ruleId(), s.exceptionId(), s.status(), s.changed(), s.reason(), s.ruleId() == null,
                    s.status() == Status.OPEN ? SessionCalendar.slots(s) : List.of());
            }).toList();
    }

    /**
     * One session by its key ("R:<rule>:<date>" or "X:<exception>"), with names and slots, as it stands now; empty
     * when no such session exists (a rule not on that day, an undone extra session). For appointments (DEV-026).
     * Does not check permissions: callers do.
     */
    @Transactional(readOnly = true)
    public Optional<ScheduleDtos.Session> sessionByKey(UUID tenantId, String key) {
        TenantScope.apply(jdbc, tenantId);
        UUID doctorId;
        LocalDate date;
        try {
            if (key.startsWith("R:")) {
                String[] p = key.split(":");
                if (p.length != 3) return Optional.empty();
                var r = jdbc.sql("SELECT * FROM schedule_rule WHERE id = ?").param(UUID.fromString(p[1]))
                    .query((rs, n) -> calendarRule(rs)).optional();
                if (r.isEmpty()) return Optional.empty();
                doctorId = r.get().doctorId();
                date = LocalDate.parse(p[2]);
            } else if (key.startsWith("X:")) {
                var x = jdbc.sql("SELECT * FROM schedule_exception WHERE id = ? AND kind = 'EXTRA'").param(UUID.fromString(key.substring(2)))
                    .query((rs, n) -> calendarException(rs)).optional();
                if (x.isEmpty()) return Optional.empty();
                doctorId = x.get().doctorId();
                date = x.get().from();
            } else return Optional.empty();
        } catch (IllegalArgumentException | java.time.format.DateTimeParseException e) {
            return Optional.empty();
        }
        var found = sessionsOf(doctorId, date, date).stream().filter(s -> s.key().equals(key)).findFirst();
        if (found.isEmpty()) return Optional.empty();
        var s = found.get();
        Doctor d = doctor(doctorId);
        return Optional.of(new ScheduleDtos.Session(s.key(), s.date(), d.id(), d.fullName(), d.specialty(), s.facilityId(),
            facilityNames().getOrDefault(s.facilityId(), ""), s.start(), s.end(), s.slotMinutes(), s.maxPatients(), s.room(),
            s.ruleId(), s.exceptionId(), s.status(), s.changed(), s.reason(), s.ruleId() == null,
            s.status() == Status.OPEN ? SessionCalendar.slots(s) : List.of()));
    }

    // ================================================================ helpers

    private void checkRuleFits(SessionCalendar.Rule candidate, UUID replacing) {
        List<SessionCalendar.Rule> others = jdbc.sql("""
            SELECT * FROM schedule_rule WHERE doctor_id = ? AND id <> ? AND (valid_to IS NULL OR valid_to >= valid_from)""")
            .params(candidate.doctorId(), replacing == null ? candidate.id() : replacing)
            .query((rs, n) -> calendarRule(rs)).list();
        for (var o : others)
            if (SessionCalendar.weeklyOverlap(candidate, o))
                throw new UserError("schedule-overlap", "The doctor already has a session at that time" +
                    (o.facilityId().equals(candidate.facilityId()) ? "." : " at another branch."));
    }

    /** A one-day session (changed or extra) must not run into another session of the doctor at any branch. */
    private void checkSessionFits(UUID doctorId, LocalDate date, LocalTime start, LocalTime end, String ignoreKey, UUID... ignoreExceptions) {
        var me = new SessionCalendar.Session("new", date, doctorId, null, date.atTime(start), SessionCalendar.endOf(date, start, end),
            10, null, null, null, null, Status.OPEN, false, null);
        Set<UUID> ignore = Set.of(ignoreExceptions);
        for (var s : sessionsOf(doctorId, date.minusDays(1), date.plusDays(1), ignore)) {
            if (s.key().equals(ignoreKey) || s.status() != Status.OPEN) continue;
            if (s.overlaps(me)) throw new UserError("schedule-overlap", "The doctor already has a session at that time.");
        }
    }

    private void requireOpenRuleSession(SessionCalendar.Rule r, LocalDate date) {
        notPast(date);
        var s = sessionsOf(r.doctorId(), date, date).stream().filter(x -> r.id().equals(x.ruleId())).findFirst()
            .orElseThrow(() -> new UserError("no-session-that-day", "This timetable has no session on that day."));
        if (s.status() == Status.ON_LEAVE) throw new UserError("doctor-on-leave", "The doctor is on leave that day.");
        if (s.status() == Status.CANCELLED || s.changed())
            throw new UserError("already-changed", "That session is already cancelled or changed. Undo that first.");
    }

    private List<SessionCalendar.Session> sessionsOf(UUID doctorId, LocalDate from, LocalDate to) {
        return sessionsOf(doctorId, from, to, Set.of());
    }

    private List<SessionCalendar.Session> sessionsOf(UUID doctorId, LocalDate from, LocalDate to, Set<UUID> ignoreExceptions) {
        var rules = jdbc.sql("SELECT * FROM schedule_rule WHERE doctor_id = ? AND valid_from <= ? AND (valid_to IS NULL OR valid_to >= ?)")
            .params(doctorId, to, from).query((rs, n) -> calendarRule(rs)).list();
        var xs = jdbc.sql("SELECT * FROM schedule_exception WHERE doctor_id = ? AND undone_at IS NULL AND from_date <= ? AND to_date >= ?")
            .params(doctorId, to, from).query((rs, n) -> calendarException(rs)).list()
            .stream().filter(x -> !ignoreExceptions.contains(x.id())).toList();
        return SessionCalendar.expand(rules, xs, from, to);
    }

    private static void notPast(LocalDate d) {
        if (d.isBefore(today())) throw new UserError("date-in-past", "Past days cannot be changed.");
    }

    private void insertRule(CurrentUser user, SessionCalendar.Rule r) {
        jdbc.sql("""
            INSERT INTO schedule_rule (id, tenant_id, doctor_id, facility_id, weekday, start_time, end_time, slot_minutes,
                                       max_patients, room, valid_from, valid_to, created_by)
            VALUES (:id, :tenant, :doctor, :facility, :weekday, :start, :end, :slot, :max, :room, :from, :to, :by)""")
            .param("id", r.id()).param("tenant", user.tenantId()).param("doctor", r.doctorId()).param("facility", r.facilityId())
            .param("weekday", r.weekday()).param("start", r.start()).param("end", r.end()).param("slot", r.slotMinutes())
            .param("max", r.maxPatients()).param("room", r.room()).param("from", r.validFrom()).param("to", r.validTo())
            .param("by", user.userId()).update();
    }

    private void endRuleAt(CurrentUser user, UUID ruleId, LocalDate lastDay) {
        jdbc.sql("UPDATE schedule_rule SET valid_to = ?, ended_by = ?, version = version + 1 WHERE id = ?")
            .params(lastDay, user.userId(), ruleId).update();
    }

    private UUID insertException(CurrentUser user, UUID doctorId, Kind kind, UUID facility, UUID ruleId, LocalDate from, LocalDate to,
                                 LocalTime start, LocalTime end, Integer slot, Integer max, String room, String reason) {
        UUID id = Ids.newId();
        jdbc.sql("""
            INSERT INTO schedule_exception (id, tenant_id, doctor_id, kind, facility_id, rule_id, from_date, to_date, start_time,
                                            end_time, slot_minutes, max_patients, room, reason, created_by)
            VALUES (:id, :tenant, :doctor, :kind, :facility, :rule, :from, :to, :start, :end, :slot, :max, :room, :reason, :by)""")
            .param("id", id).param("tenant", user.tenantId()).param("doctor", doctorId).param("kind", kind.name())
            .param("facility", facility).param("rule", ruleId).param("from", from).param("to", to).param("start", start)
            .param("end", end).param("slot", slot).param("max", max).param("room", room).param("reason", clean(reason))
            .param("by", user.userId()).update();
        return id;
    }

    private static Map<String, Object> ruleDetails(SessionCalendar.Rule r) {
        var m = new LinkedHashMap<String, Object>();
        m.put("rule", r.id().toString()); m.put("weekday", r.weekday()); m.put("start", r.start().toString());
        m.put("end", r.end().toString()); m.put("slotMinutes", r.slotMinutes()); m.put("from", r.validFrom().toString());
        return m;
    }

    /** DEV-032: a doctor's name, qualification and registration number for printed documents. No permission check. */
    @Transactional(readOnly = true)
    public Optional<Doctor> doctorCard(UUID tenantId, UUID doctorId) {
        TenantScope.apply(jdbc, tenantId);
        return jdbc.sql("SELECT * FROM doctor WHERE id = ?").param(doctorId).query((rs, n) -> doctor(rs)).optional();
    }

    private Doctor doctor(UUID id) {
        return jdbc.sql("SELECT * FROM doctor WHERE id = ?").param(id).query((rs, n) -> doctor(rs)).optional()
            .orElseThrow(() -> new UserError("doctor-not-found", "That doctor was not found."));
    }

    private static Doctor doctor(ResultSet rs) throws SQLException {
        return new Doctor(rs.getObject("id", UUID.class), rs.getString("full_name"), rs.getString("specialty"),
            rs.getString("qualification"), rs.getString("registration_number"), rs.getInt("slot_minutes"),
            rs.getBoolean("active"), rs.getString("user_id") != null, rs.getInt("version"), rs.getObject("department_id", UUID.class));
    }

    /** DEV-020: a department of this hospital (the foreign key alone would accept another hospital's id). */
    private UUID department(UUID id) {
        if (id == null) return null;
        if (jdbc.sql("SELECT count(*) FROM department WHERE id = ? AND active").param(id).query(Long.class).single() == 0)
            throw new UserError("department-not-found", "That department was not found.");
        return id;
    }

    private SessionCalendar.Rule calendarRule(UUID id) {
        return jdbc.sql("SELECT * FROM schedule_rule WHERE id = ?").param(id).query((rs, n) -> calendarRule(rs)).optional()
            .orElseThrow(() -> new UserError("rule-not-found", "That timetable entry was not found."));
    }

    private static SessionCalendar.Rule calendarRule(ResultSet rs) throws SQLException {
        return new SessionCalendar.Rule(rs.getObject("id", UUID.class), rs.getObject("doctor_id", UUID.class),
            rs.getObject("facility_id", UUID.class), rs.getInt("weekday"), rs.getObject("start_time", LocalTime.class),
            rs.getObject("end_time", LocalTime.class), rs.getInt("slot_minutes"), (Integer) rs.getObject("max_patients"),
            rs.getString("room"), rs.getObject("valid_from", LocalDate.class), rs.getObject("valid_to", LocalDate.class));
    }

    private static SessionCalendar.Exception calendarException(ResultSet rs) throws SQLException {
        return new SessionCalendar.Exception(rs.getObject("id", UUID.class), rs.getObject("doctor_id", UUID.class),
            Kind.valueOf(rs.getString("kind")), rs.getObject("facility_id", UUID.class), rs.getObject("rule_id", UUID.class),
            rs.getObject("from_date", LocalDate.class), rs.getObject("to_date", LocalDate.class),
            rs.getObject("start_time", LocalTime.class), rs.getObject("end_time", LocalTime.class),
            (Integer) rs.getObject("slot_minutes"), (Integer) rs.getObject("max_patients"), rs.getString("room"), rs.getString("reason"));
    }

    private ScheduleDtos.Rule rule(UUID id) {
        LocalDate today = today();
        return jdbc.sql("SELECT r.*, f.name AS facility_name FROM schedule_rule r JOIN facility f ON f.id = r.facility_id WHERE r.id = ?")
            .param(id).query((rs, n) -> ruleView(rs, today)).single();
    }

    private static ScheduleDtos.Rule ruleView(ResultSet rs, LocalDate today) throws SQLException {
        var r = calendarRule(rs);
        boolean current = r.validTo() == null || !r.validTo().isBefore(today);
        return new ScheduleDtos.Rule(r.id(), r.doctorId(), r.facilityId(), rs.getString("facility_name"), r.weekday(), r.start(),
            r.end(), !r.end().isAfter(r.start()), r.slotMinutes(), r.maxPatients(), r.room(), r.validFrom(), r.validTo(), current);
    }

    private ScheduleException exception(UUID id, Integer affected) {
        return jdbc.sql("SELECT e.*, f.name AS facility_name FROM schedule_exception e LEFT JOIN facility f ON f.id = e.facility_id WHERE e.id = ?")
            .param(id).query((rs, n) -> exceptionView(rs, affected)).optional()
            .orElseThrow(() -> new UserError("exception-not-found", "That leave or change was not found."));
    }

    private static ScheduleException exceptionView(ResultSet rs, Integer affected) throws SQLException {
        var e = calendarException(rs);
        var undone = rs.getTimestamp("undone_at");
        return new ScheduleException(e.id(), e.doctorId(), e.kind(), e.facilityId(), rs.getString("facility_name"), e.ruleId(),
            e.from(), e.to(), e.start(), e.end(), e.slotMinutes(), e.maxPatients(), e.room(), e.reason(),
            rs.getTimestamp("created_at").toInstant(), undone == null ? null : undone.toInstant(), rs.getString("undo_reason"), affected);
    }

    private Map<UUID, String> facilityNames() {
        return jdbc.sql("SELECT id, name FROM facility").query((rs, n) -> Map.entry(rs.getObject(1, UUID.class), rs.getString(2)))
            .list().stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    static String clean(String s) { return s == null ? "" : s.strip().replaceAll("\\s+", " "); }
    static String blankToNull(String s) { return s == null || s.isBlank() ? null : clean(s); }
}
