package in.amracare.shared;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;

/** Hospital time is India Standard Time, whatever the server's own zone. */
public final class IstClock {
    public static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private final Clock clock;

    public IstClock(Clock clock) { this.clock = clock.withZone(IST); }
    public static IstClock system() { return new IstClock(Clock.systemUTC()); }

    public LocalDate today() { return LocalDate.now(clock); }
    public LocalDateTime now() { return LocalDateTime.now(clock); }

    /** Indian financial year label for a date: 1 April 2026 to 31 March 2027 is "2026-27". */
    public static String financialYear(LocalDate d) {
        int start = d.getMonthValue() >= 4 ? d.getYear() : d.getYear() - 1;
        return start + "-" + String.format("%02d", (start + 1) % 100);
    }
}
