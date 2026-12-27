package in.amracare.payroll;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/** DEV-078 EC-52: when a missing check-out is flagged; how far a punch is from the branch. */
class AttendanceMathTest {
    @Test void aDayDutyLeftOpenIsFlaggedTheNextMorning() {
        Instant in = Instant.parse("2028-03-06T01:25:00Z");             // 06:55 IST, morning duty 07:00–15:00
        Instant end = Instant.parse("2028-03-06T09:30:00Z");            // 15:00 IST
        assertThat(AttendanceMath.flagAt(in, end)).isEqualTo(Instant.parse("2028-03-07T02:30:00Z"));   // 08:00 IST the 7th
    }

    @Test void aNightDutyIsFlaggedTwoHoursAfterItsEndNotAtEight() {
        Instant in = Instant.parse("2028-03-05T16:25:00Z");             // 21:55 IST, night 22:00–07:00
        Instant end = Instant.parse("2028-03-06T01:30:00Z");            // 07:00 IST the 6th
        assertThat(AttendanceMath.flagAt(in, end)).isEqualTo(Instant.parse("2028-03-06T03:30:00Z"));   // 09:00 IST the 6th
    }

    @Test void distancesAroundAmravati() {
        // Rajapeth to Badnera, Amravati: about 9.7 km
        assertThat(AttendanceMath.distanceMetres(20.9320, 77.7523, 20.8650, 77.7960)).isBetween(8_500, 9_500);
        assertThat(AttendanceMath.distanceMetres(20.9320, 77.7523, 20.9320, 77.7523)).isZero();
        assertThat(AttendanceMath.distanceMetres(20.9320, 77.7523, 20.9329, 77.7523)).isBetween(95, 105);   // 0.0009° north ≈ 100 m
        assertThat(AttendanceMath.minutes(Instant.parse("2028-03-06T01:25:00Z"), Instant.parse("2028-03-06T09:40:00Z"))).isEqualTo(495);
    }
}
