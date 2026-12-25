package in.amracare.ipd;

import in.amracare.ipd.BedDays.Rule;
import in.amracare.ipd.BedDays.Stay;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** DEV-056 EC-36: the three bed-day rules over midnight, a month end and a leap day (handbook 9ap). */
class BedDaysTest {
    static Instant ist(int y, int m, int d, int h, int min) { return LocalDateTime.of(y, m, d, h, min).atZone(in.amracare.shared.IstClock.IST).toInstant(); }
    static final UUID GEN = UUID.randomUUID(), ICU = UUID.randomUUID(), ITEM_G = UUID.randomUUID(), ITEM_I = UUID.randomUUID();
    static Stay general(Instant s, Instant e) { return new Stay(s, e, GEN, ITEM_G, 150_000, "General", "G1"); }
    static Stay icu(Instant s, Instant e) { return new Stay(s, e, ICU, ITEM_I, 600_000, "ICU", "I1"); }
    static int count(Rule r, Instant in, Instant out) { return BedDays.days(r, 6, List.of(general(in, null)), out).size(); }

    @Test void ec36InBeforeMidnightOutNextMorning() {
        Instant in = ist(2027, 3, 8, 22, 30), out = ist(2027, 3, 9, 9, 0);
        assertThat(count(Rule.CALENDAR_DAY, in, out)).isEqualTo(2);        // 8 and 9 March
        assertThat(count(Rule.TWENTY_FOUR_HOURS, in, out)).isEqualTo(1);   // 10.5 hours of the first 24
        assertThat(count(Rule.MINIMUM_STAY, in, out)).isEqualTo(1);        // under a day is still one day
    }

    @Test void theRulesPartWhenTheLastPartIsShort() {
        Instant in = ist(2027, 3, 8, 22, 30);
        Instant out = ist(2027, 3, 10, 2, 0);                              // 27.5 hours
        assertThat(count(Rule.CALENDAR_DAY, in, out)).isEqualTo(3);
        assertThat(count(Rule.TWENTY_FOUR_HOURS, in, out)).isEqualTo(2);
        assertThat(count(Rule.MINIMUM_STAY, in, out)).isEqualTo(1);        // 3.5 hours after the first 24: under 6
        assertThat(count(Rule.MINIMUM_STAY, in, ist(2027, 3, 10, 4, 30))).isEqualTo(2);   // exactly 6 hours more: a day
        assertThat(count(Rule.MINIMUM_STAY, in, ist(2027, 3, 10, 4, 29))).isEqualTo(1);
    }

    @Test void aNewDayStartsTheMinuteItsBoundaryPasses() {
        Instant in = ist(2027, 3, 8, 10, 0);
        assertThat(count(Rule.TWENTY_FOUR_HOURS, in, ist(2027, 3, 9, 10, 0))).isEqualTo(1);
        assertThat(count(Rule.TWENTY_FOUR_HOURS, in, ist(2027, 3, 9, 10, 1))).isEqualTo(2);
        assertThat(count(Rule.CALENDAR_DAY, in, ist(2027, 3, 8, 23, 59))).isEqualTo(1);
        assertThat(count(Rule.CALENDAR_DAY, in, ist(2027, 3, 9, 0, 0))).isEqualTo(2);
        assertThat(count(Rule.CALENDAR_DAY, in, in)).isEqualTo(1);
        assertThat(count(Rule.TWENTY_FOUR_HOURS, in, in)).isEqualTo(1);
    }

    @Test void monthEndAndLeapDay() {
        // 28 Feb to 1 Mar 2028 crosses 29 Feb (2028 is a leap year): three calendar days, two days of 24 hours
        Instant in = ist(2028, 2, 28, 20, 0), out = ist(2028, 3, 1, 8, 0);
        var days = BedDays.days(Rule.CALENDAR_DAY, 6, List.of(general(in, null)), out);
        assertThat(days).extracting(BedDays.Day::date).containsExactly(LocalDate.of(2028, 2, 28), LocalDate.of(2028, 2, 29), LocalDate.of(2028, 3, 1));
        assertThat(count(Rule.TWENTY_FOUR_HOURS, in, out)).isEqualTo(2);
        // the same dates in 2027 (no 29 February): two calendar days
        assertThat(count(Rule.CALENDAR_DAY, ist(2027, 2, 28, 20, 0), ist(2027, 3, 1, 8, 0))).isEqualTo(2);
        // over a month and a year end
        assertThat(count(Rule.CALENDAR_DAY, ist(2027, 12, 31, 23, 0), ist(2028, 1, 1, 1, 0))).isEqualTo(2);
        assertThat(count(Rule.TWENTY_FOUR_HOURS, ist(2027, 12, 31, 23, 0), ist(2028, 1, 1, 1, 0))).isEqualTo(1);
    }

    @Test void aCalendarDayStartsAtMidnightIstNotUtc() {
        // 01:00 IST is 19:30 UTC the day before: still one IST date
        Instant in = ist(2027, 3, 8, 1, 0), out = ist(2027, 3, 8, 23, 0);
        assertThat(count(Rule.CALENDAR_DAY, in, out)).isEqualTo(1);
    }

    @Test void eachDayIsChargedAtTheDearestBedThatDay() {
        Instant in = ist(2027, 3, 8, 22, 30), move = ist(2027, 3, 9, 15, 0), back = ist(2027, 3, 10, 9, 0), out = ist(2027, 3, 11, 9, 0);
        var stays = List.of(general(in, move), icu(move, back), general(back, null));
        var cal = BedDays.days(Rule.CALENDAR_DAY, 6, stays, out);
        assertThat(cal).extracting(d -> d.chargedAt().className()).containsExactly("General", "ICU", "ICU", "General");
        var cyc = BedDays.days(Rule.TWENTY_FOUR_HOURS, 6, stays, out);   // 8 22:30–9 22:30 ICU from 15:00; 9 22:30–10 22:30 ICU till 09:00
        assertThat(cyc).extracting(d -> d.chargedAt().className()).containsExactly("ICU", "ICU", "General");
        // a move at the very minute the next day begins does not charge the old bed for it
        var edge = BedDays.days(Rule.CALENDAR_DAY, 6, List.of(icu(in, ist(2027, 3, 9, 0, 0)), general(ist(2027, 3, 9, 0, 0), null)), out);
        assertThat(edge).extracting(d -> d.chargedAt().className()).containsExactly("ICU", "General", "General", "General");
    }
}
