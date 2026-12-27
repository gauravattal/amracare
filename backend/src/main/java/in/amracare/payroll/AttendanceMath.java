package in.amracare.payroll;

import java.time.*;

/**
 * DEV-078 (EC-52): distance from the branch and when an open check-in is flagged. Pure; tested in AttendanceMathTest.
 * An open check-in is flagged once its expected end is two hours past and it is the next morning (08:00 India time on
 * a day after the check-in), whichever is later: a day duty left open is flagged next morning, a night duty two hours
 * after it should have ended.
 */
final class AttendanceMath {
    private AttendanceMath() {}

    static final Duration GRACE = Duration.ofHours(2);
    static final LocalTime MORNING = LocalTime.of(8, 0);
    static final Duration NO_DUTY = Duration.ofHours(12);

    /** Great-circle distance in metres (haversine). */
    static int distanceMetres(double lat1, double lon1, double lat2, double lon2) {
        double r = 6_371_000, p1 = Math.toRadians(lat1), p2 = Math.toRadians(lat2);
        double dp = Math.toRadians(lat2 - lat1), dl = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dp / 2) * Math.sin(dp / 2) + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2);
        return (int) Math.round(2 * r * Math.asin(Math.min(1, Math.sqrt(a))));
    }

    static Instant flagAt(Instant checkIn, Instant expectedEnd) {
        Instant morning = checkIn.atZone(ShiftMath.IST).toLocalDate().plusDays(1).atTime(MORNING).atZone(ShiftMath.IST).toInstant();
        Instant late = expectedEnd.plus(GRACE);
        return late.isAfter(morning) ? late : morning;
    }

    /** Minutes between check-in and check-out (or a confirmed end), at least 0. */
    static int minutes(Instant in, Instant out) { return (int) Math.max(0, Duration.between(in, out).toMinutes()); }
}
