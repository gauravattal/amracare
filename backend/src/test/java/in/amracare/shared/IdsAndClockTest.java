package in.amracare.shared;

import org.junit.jupiter.api.Test;
import java.time.*;
import static org.assertj.core.api.Assertions.*;

class IdsAndClockTest {
    @Test void uuidV7CarriesItsTimeAndSortsByIt() {
        var t = Instant.parse("2026-12-11T04:30:00Z");
        var a = Ids.newId(Clock.fixed(t, ZoneOffset.UTC));
        var b = Ids.newId(Clock.fixed(t.plusMillis(1), ZoneOffset.UTC));
        assertThat(a.version()).isEqualTo(7);
        assertThat(a.variant()).isEqualTo(2);
        assertThat(Ids.timestampOf(a)).isEqualTo(t.toEpochMilli());
        assertThat(a.toString().compareTo(b.toString())).isNegative();
    }
    @Test void idsMadeInTheSameMillisecondKeepTheirOrder() {
        var c = Clock.fixed(Instant.parse("2026-12-20T10:00:00Z"), ZoneOffset.UTC);
        java.util.UUID prev = Ids.newId(c);
        for (int i = 0; i < 10_000; i++) {   // more than the 12-bit counter holds
            var next = Ids.newId(c);
            assertThat(next.toString().compareTo(prev.toString())).isPositive();
            assertThat(next.version()).isEqualTo(7);
            prev = next;
        }
    }
    @Test void hospitalDateIsIstNotUtc() {
        // 20:00 UTC on 31 March is 01:30 IST on 1 April: a new financial year in the hospital
        var c = new IstClock(Clock.fixed(Instant.parse("2027-03-31T20:00:00Z"), ZoneOffset.UTC));
        assertThat(c.today()).isEqualTo(LocalDate.of(2027, 4, 1));
        assertThat(IstClock.financialYear(c.today())).isEqualTo("2027-28");
        assertThat(IstClock.financialYear(LocalDate.of(2027, 3, 31))).isEqualTo("2026-27");
    }
}
