package in.amracare.ipd;

import in.amracare.shared.IstClock;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * DEV-056 bed-day rules (handbook 9ap, EC-36). Which bed days a stay has started by a moment (now, or the discharge),
 * and the bed each is charged at. Pure: no database, no clock. Day boundaries are in IST (no daylight saving).
 * <ul>
 *   <li>CALENDAR_DAY: one day for every IST calendar date from the admission's to the discharge's, both counted.
 *       In at 22:30, out at 09:00 the next morning: 2 days.</li>
 *   <li>TWENTY_FOUR_HOURS: one day for every 24 hours started from the time of admission. 22:30 to 09:00: 1 day;
 *       a day is added the minute the next 24 hours begin.</li>
 *   <li>MINIMUM_STAY: whole 24 hours from admission, and the part after them counts as a day only when it is at least
 *       {@code minStayHours} long. 22:30 to 09:00 (10.5 hours, minimum 6): 1 day; 22:30 to 02:00 two nights later
 *       (27.5 hours): 1 day, as the 3.5 hours after the first 24 are under the minimum.</li>
 * </ul>
 * Every stay is at least one day. Each day is charged at the highest daily rate of the beds occupied during it.
 */
public final class BedDays {
    private BedDays() {}

    public enum Rule { CALENDAR_DAY, TWENTY_FOUR_HOURS, MINIMUM_STAY }

    /** A time in one bed: [start, end), end null while the patient is still there. */
    public record Stay(Instant start, Instant end, UUID bedClassId, UUID chargeItemId, long ratePaise, String className, String bedCode) {}

    /** Bed day number n (from 1), its whole span (the day now begun runs to its natural end), and the stay it is charged at. */
    public record Day(int n, Instant start, Instant end, LocalDate date, Stay chargedAt) {}

    static final Duration DAY = Duration.ofHours(24);

    /** The days started by {@code until}, in order. {@code stays} in time order, the first starting at admission. */
    public static List<Day> days(Rule rule, int minStayHours, List<Stay> stays, Instant until) {
        if (stays.isEmpty()) throw new IllegalArgumentException("no stays");
        Instant admitted = stays.get(0).start();
        if (until.isBefore(admitted)) until = admitted;
        List<Instant[]> spans = new ArrayList<>();
        switch (rule) {
            case CALENDAR_DAY -> {
                LocalDate d = date(admitted), last = date(until);
                for (; !d.isAfter(last); d = d.plusDays(1)) {
                    Instant s = max(admitted, d.atStartOfDay(IstClock.IST).toInstant());
                    Instant e = d.plusDays(1).atStartOfDay(IstClock.IST).toInstant();
                    spans.add(new Instant[]{s, e});
                }
            }
            case TWENTY_FOUR_HOURS, MINIMUM_STAY -> {
                long minutes = Duration.between(admitted, until).toMinutes();
                long full = minutes / DAY.toMinutes(), rest = minutes % DAY.toMinutes();
                long n = rule == Rule.TWENTY_FOUR_HOURS ? full + (rest > 0 ? 1 : 0)
                    : full + (rest >= Duration.ofHours(minStayHours).toMinutes() ? 1 : 0);
                n = Math.max(1, n);
                for (long i = 0; i < n; i++) {
                    Instant s = admitted.plus(DAY.multipliedBy(i));
                    spans.add(new Instant[]{s, s.plus(DAY)});
                }
            }
        }
        List<Day> out = new ArrayList<>();
        for (int i = 0; i < spans.size(); i++) {
            Instant s = spans.get(i)[0], e = spans.get(i)[1];
            out.add(new Day(i + 1, s, e, date(s), chargedAt(stays, s, e, until)));
        }
        return out;
    }

    /** The dearest bed occupied for any time within [s, e), a stay still open counting up to {@code until}; failing that, the bed occupied at s. */
    static Stay chargedAt(List<Stay> stays, Instant s, Instant e, Instant until) {
        Stay best = null, at = null;
        for (Stay st : stays) {
            Instant end = st.end() == null ? until : st.end();
            boolean overlaps = st.start().isBefore(e) && end.isAfter(s);
            if (overlaps && (best == null || st.ratePaise() > best.ratePaise())) best = st;
            if (!st.start().isAfter(s) && (st.end() == null || st.end().isAfter(s))) at = st;
        }
        if (best != null) return best;
        if (at != null) return at;
        return stays.stream().max(Comparator.comparing(Stay::start)).orElseThrow();
    }

    static LocalDate date(Instant i) { return LocalDate.ofInstant(i, IstClock.IST); }
    private static Instant max(Instant a, Instant b) { return a.isAfter(b) ? a : b; }
}
