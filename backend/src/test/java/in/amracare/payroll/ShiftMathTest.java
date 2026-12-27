package in.amracare.payroll;

import org.junit.jupiter.api.Test;

import java.time.*;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** DEV-077 EC-51: a night shift belongs to its start date; its minutes split by date only for allowance rules. */
class ShiftMathTest {
    static final LocalDate D = LocalDate.of(2028, 3, 5);

    @Test void aNightShiftEndsTheNextDayAndSplitsItsMinutesByDate() {
        var t = ShiftMath.times(D, LocalTime.of(22, 0), LocalTime.of(7, 0));
        assertThat(ShiftMath.overnight(LocalTime.of(22, 0), LocalTime.of(7, 0))).isTrue();
        assertThat(t.start()).isEqualTo(Instant.parse("2028-03-05T16:30:00Z"));
        assertThat(t.end()).isEqualTo(Instant.parse("2028-03-06T01:30:00Z"));
        assertThat(ShiftMath.minutesByDate(t.start(), t.end())).isEqualTo(Map.of(D, 120, D.plusDays(1), 420));
        assertThat(ShiftMath.paidMinutes(t.start(), t.end(), 60)).isEqualTo(480);
    }

    @Test void aDayShiftStaysOnItsDayAndMidnightEndsAreTheNextDay() {
        var day = ShiftMath.times(D, LocalTime.of(7, 0), LocalTime.of(15, 0));
        assertThat(ShiftMath.minutesByDate(day.start(), day.end())).isEqualTo(Map.of(D, 480));
        var toMidnight = ShiftMath.times(D, LocalTime.of(16, 0), LocalTime.MIDNIGHT);
        assertThat(ShiftMath.minutesByDate(toMidnight.start(), toMidnight.end())).isEqualTo(Map.of(D, 480));
        var full = ShiftMath.times(D, LocalTime.of(8, 0), LocalTime.of(8, 0));   // a 24-hour duty
        assertThat(ShiftMath.minutesByDate(full.start(), full.end())).isEqualTo(Map.of(D, 960, D.plusDays(1), 480));
    }

    @Test void touchingShiftsDoNotOverlap() {
        var night = ShiftMath.times(D, LocalTime.of(22, 0), LocalTime.of(7, 0));
        var morning = ShiftMath.times(D.plusDays(1), LocalTime.of(7, 0), LocalTime.of(15, 0));
        var early = ShiftMath.times(D.plusDays(1), LocalTime.of(6, 0), LocalTime.of(14, 0));
        assertThat(ShiftMath.overlap(night.start(), night.end(), morning.start(), morning.end())).isFalse();
        assertThat(ShiftMath.overlap(night.start(), night.end(), early.start(), early.end())).isTrue();
    }
}
