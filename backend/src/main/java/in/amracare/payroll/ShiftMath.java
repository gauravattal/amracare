package in.amracare.payroll;

import java.time.*;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * DEV-077 (EC-51): when a shift starts and ends, and its minutes by calendar date. A duty belongs to the day its shift
 * starts; a shift whose end is at or before its start ends the next day. Minutes by date are clock minutes on each date
 * in India's time (for allowance rules such as night hours); paid minutes are the whole duty less its break.
 * Pure; tested in ShiftMathTest.
 */
final class ShiftMath {
    static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private ShiftMath() {}

    record Times(Instant start, Instant end) {}

    static boolean overnight(LocalTime start, LocalTime end) { return !end.isAfter(start); }

    static Times times(LocalDate day, LocalTime start, LocalTime end) {
        LocalDateTime s = day.atTime(start);
        LocalDateTime e = (overnight(start, end) ? day.plusDays(1) : day).atTime(end);
        return new Times(s.atZone(IST).toInstant(), e.atZone(IST).toInstant());
    }

    static Map<LocalDate, Integer> minutesByDate(Instant start, Instant end) {
        Map<LocalDate, Integer> out = new LinkedHashMap<>();
        ZonedDateTime t = start.atZone(IST), stop = end.atZone(IST);
        while (t.isBefore(stop)) {
            ZonedDateTime midnight = t.toLocalDate().plusDays(1).atStartOfDay(IST);
            ZonedDateTime until = midnight.isBefore(stop) ? midnight : stop;
            out.merge(t.toLocalDate(), (int) Duration.between(t, until).toMinutes(), Integer::sum);
            t = until;
        }
        return out;
    }

    static int paidMinutes(Instant start, Instant end, int breakMinutes) {
        return Math.max(0, (int) Duration.between(start, end).toMinutes() - breakMinutes);
    }

    static boolean overlap(Instant aStart, Instant aEnd, Instant bStart, Instant bEnd) {
        return aStart.isBefore(bEnd) && bStart.isBefore(aEnd);
    }
}
