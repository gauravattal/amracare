package in.amracare.opd;

import java.time.*;
import java.util.*;

/**
 * DEV-025: turns a doctor's weekly timetable and its exceptions into the OPD sessions of real dates, and a session into
 * its appointment slots. Pure Java, no database: {@link Schedules} loads the rows, this decides. Handbook 9h.
 * <ul>
 *   <li>A rule applies on dates of its weekday from {@code validFrom} to {@code validTo} (inclusive).</li>
 *   <li>A session whose end time is not after its start time runs past midnight and ends the next day; it belongs to
 *       the day it starts (EC-16).</li>
 *   <li>Exceptions win in this order: LEAVE (the doctor is away; every branch, or one) &gt; CANCEL (that session is
 *       off) &gt; CHANGE (other hours that day). EXTRA adds a one-off session.</li>
 *   <li>Sessions off for leave or a cancellation are still listed, with their status and reason, so the desk can tell
 *       patients why.</li>
 * </ul>
 */
public final class SessionCalendar {
    private SessionCalendar() {}

    public enum Kind { LEAVE, CANCEL, CHANGE, EXTRA }
    public enum Status { OPEN, CANCELLED, ON_LEAVE }

    public record Rule(UUID id, UUID doctorId, UUID facilityId, int weekday, LocalTime start, LocalTime end,
                       int slotMinutes, Integer maxPatients, String room, LocalDate validFrom, LocalDate validTo) {
        boolean appliesOn(LocalDate d) {
            return d.getDayOfWeek().getValue() == weekday && !d.isBefore(validFrom) && (validTo == null || !d.isAfter(validTo));
        }
    }

    public record Exception(UUID id, UUID doctorId, Kind kind, UUID facilityId, UUID ruleId, LocalDate from, LocalDate to,
                            LocalTime start, LocalTime end, Integer slotMinutes, Integer maxPatients, String room, String reason) {
        boolean covers(LocalDate d) { return !d.isBefore(from) && !d.isAfter(to); }
    }

    /**
     * One session on one date. key is stable: "R:<rule id>:<date>" for a timetable session, "X:<exception id>" for an
     * extra one; appointments and tokens (DEV-026, DEV-027) attach to it.
     */
    public record Session(String key, LocalDate date, UUID doctorId, UUID facilityId, LocalDateTime start, LocalDateTime end,
                          int slotMinutes, Integer maxPatients, String room, UUID ruleId, UUID exceptionId, Status status,
                          boolean changed, String reason) {
        public boolean overlaps(Session o) { return start.isBefore(o.end) && o.start.isBefore(end); }
    }

    public static LocalDateTime endOf(LocalDate date, LocalTime start, LocalTime end) {
        return end.isAfter(start) ? date.atTime(end) : date.plusDays(1).atTime(end);
    }

    /** Every session of the given rules and exceptions from {@code from} to {@code to} (inclusive), in time order. */
    public static List<Session> expand(Collection<Rule> rules, Collection<Exception> exceptions, LocalDate from, LocalDate to) {
        List<Session> out = new ArrayList<>();
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
            final LocalDate date = d;
            for (Rule r : rules) {
                if (!r.appliesOn(date)) continue;
                Exception leave = find(exceptions, e -> e.kind() == Kind.LEAVE && e.doctorId().equals(r.doctorId()) && e.covers(date)
                    && (e.facilityId() == null || e.facilityId().equals(r.facilityId())));
                Exception cancel = find(exceptions, e -> e.kind() == Kind.CANCEL && r.id().equals(e.ruleId()) && e.covers(date));
                Exception change = find(exceptions, e -> e.kind() == Kind.CHANGE && r.id().equals(e.ruleId()) && e.covers(date));
                String key = "R:" + r.id() + ":" + date;
                if (leave != null) {
                    out.add(fromRule(key, date, r, Status.ON_LEAVE, leave.id(), leave.reason()));
                } else if (cancel != null) {
                    out.add(fromRule(key, date, r, Status.CANCELLED, cancel.id(), cancel.reason()));
                } else if (change != null) {
                    out.add(new Session(key, date, r.doctorId(), r.facilityId(), date.atTime(change.start()),
                        endOf(date, change.start(), change.end()), change.slotMinutes(),
                        change.maxPatients() != null ? change.maxPatients() : r.maxPatients(),
                        change.room() != null ? change.room() : r.room(), r.id(), change.id(), Status.OPEN, true, change.reason()));
                } else {
                    out.add(fromRule(key, date, r, Status.OPEN, null, null));
                }
            }
            for (Exception x : exceptions) {
                if (x.kind() != Kind.EXTRA || !x.covers(date)) continue;
                Exception leave = find(exceptions, e -> e.kind() == Kind.LEAVE && e.doctorId().equals(x.doctorId()) && e.covers(date)
                    && (e.facilityId() == null || e.facilityId().equals(x.facilityId())));
                out.add(new Session("X:" + x.id(), date, x.doctorId(), x.facilityId(), date.atTime(x.start()),
                    endOf(date, x.start(), x.end()), x.slotMinutes(), x.maxPatients(), x.room(), null, x.id(),
                    leave != null ? Status.ON_LEAVE : Status.OPEN, false, leave != null ? leave.reason() : x.reason()));
            }
        }
        out.sort(Comparator.comparing(Session::start).thenComparing(s -> s.doctorId().toString()));
        return out;
    }

    private static Session fromRule(String key, LocalDate date, Rule r, Status status, UUID exceptionId, String reason) {
        return new Session(key, date, r.doctorId(), r.facilityId(), date.atTime(r.start()), endOf(date, r.start(), r.end()),
            r.slotMinutes(), r.maxPatients(), r.room(), r.id(), exceptionId, status, false, reason);
    }

    private static Exception find(Collection<Exception> xs, java.util.function.Predicate<Exception> p) {
        for (Exception e : xs) if (p.test(e)) return e;
        return null;
    }

    /** Slot start times of a session: every slotMinutes from the start while a whole slot fits before the end. */
    public static List<LocalDateTime> slots(Session s) {
        List<LocalDateTime> out = new ArrayList<>();
        for (LocalDateTime t = s.start(); !t.plusMinutes(s.slotMinutes()).isAfter(s.end()); t = t.plusMinutes(s.slotMinutes()))
            out.add(t);
        return out;
    }

    /** Whether two weekly rules of one doctor would ever run at the same time (any branch). */
    public static boolean weeklyOverlap(Rule a, Rule b) {
        boolean datesMeet = (a.validTo() == null || !a.validTo().isBefore(b.validFrom()))
            && (b.validTo() == null || !b.validTo().isBefore(a.validFrom()));
        if (!datesMeet) return false;
        long[] x = weekMinutes(a), y = weekMinutes(b);
        final long week = 7 * 24 * 60;
        for (long shift : new long[] {-week, 0, week})
            if (x[0] < y[1] + shift && y[0] + shift < x[1]) return true;
        return false;
    }

    private static long[] weekMinutes(Rule r) {
        long start = (r.weekday() - 1) * 1440L + r.start().toSecondOfDay() / 60;
        long length = Duration.between(LocalDate.EPOCH.atTime(r.start()), endOf(LocalDate.EPOCH, r.start(), r.end())).toMinutes();
        return new long[] {start, start + length};
    }
}
