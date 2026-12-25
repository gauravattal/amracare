package in.amracare.ipd;

import in.amracare.ipd.WardMedicineDtos.Frequency;
import in.amracare.shared.IstClock;

import java.time.*;
import java.util.ArrayList;
import java.util.List;

/** DEV-053 dose times (IST) for each frequency, as Indian wards usually run them. Pure; tested in WardScheduleTest. */
final class WardSchedule {
    private WardSchedule() {}

    static List<LocalTime> times(Frequency f) {
        return switch (f) {
            case OD -> hours(8);
            case BD -> hours(8, 20);
            case TDS -> hours(8, 14, 20);
            case QID -> hours(6, 12, 18, 22);
            case HS -> hours(22);
            case Q4H -> hours(2, 6, 10, 14, 18, 22);
            case Q6H -> hours(0, 6, 12, 18);
            case Q8H -> hours(6, 14, 22);
            case STAT, SOS -> List.of();
        };
    }

    /** The dose times on one IST day: from the order's start, before it was stopped. STAT is one dose at the start. */
    static List<Instant> slots(Frequency f, Instant startsAt, Instant stoppedAt, LocalDate day) {
        List<Instant> out = new ArrayList<>();
        if (f == Frequency.STAT) {
            if (LocalDate.ofInstant(startsAt, IstClock.IST).equals(day)) out.add(startsAt);
            return out;
        }
        for (LocalTime t : times(f)) {
            Instant at = day.atTime(t).atZone(IstClock.IST).toInstant();
            if (!at.isBefore(startsAt) && (stoppedAt == null || at.isBefore(stoppedAt))) out.add(at);
        }
        return out;
    }

    static boolean isSlot(Frequency f, Instant startsAt, Instant stoppedAt, Instant at) {
        return slots(f, startsAt, stoppedAt, LocalDate.ofInstant(at, IstClock.IST)).contains(at);
    }

    private static List<LocalTime> hours(int... h) {
        List<LocalTime> l = new ArrayList<>();
        for (int x : h) l.add(LocalTime.of(x, 0));
        return l;
    }
}
