package in.amracare.keycloak;

import org.junit.jupiter.api.Test;
import java.time.Instant;
import static org.assertj.core.api.Assertions.*;

class OtpChallengeTest {
    final Instant t0 = Instant.parse("2026-12-15T10:00:00Z");

    @Test void rightCodeWorksWrongCodeDoesNot() {
        var issued = OtpChallenge.issue(t0, 0);
        String code = issued.getKey();
        var ch = issued.getValue();
        assertThat(code).matches("\\d{6}");
        assertThat(ch.hash()).doesNotContain(code);
        assertThat(ch.check(code, t0.plusSeconds(60))).isEqualTo(OtpChallenge.Check.OK);
        assertThat(ch.check(" " + code.substring(0, 3) + " " + code.substring(3), t0)).isEqualTo(OtpChallenge.Check.OK);
        String wrong = code.equals("000000") ? "000001" : "000000";
        assertThat(ch.check(wrong, t0)).isEqualTo(OtpChallenge.Check.WRONG);
        assertThat(ch.check("abc", t0)).isEqualTo(OtpChallenge.Check.WRONG);
        assertThat(ch.check(null, t0)).isEqualTo(OtpChallenge.Check.WRONG);
    }

    @Test void expiresAfterTenMinutes() {
        var issued = OtpChallenge.issue(t0, 0);
        assertThat(issued.getValue().check(issued.getKey(), t0.plusSeconds(600))).isEqualTo(OtpChallenge.Check.OK);
        assertThat(issued.getValue().check(issued.getKey(), t0.plusSeconds(601))).isEqualTo(OtpChallenge.Check.EXPIRED);
    }

    @Test void fiveWrongTriesLockEvenTheRightCode() {
        var issued = OtpChallenge.issue(t0, 0);
        var ch = issued.getValue();
        for (int i = 0; i < 5; i++) ch = ch.withFailedAttempt();
        assertThat(ch.attemptsLeft()).isZero();
        assertThat(ch.check(issued.getKey(), t0)).isEqualTo(OtpChallenge.Check.LOCKED);
    }

    @Test void resendNeedsThirtySecondsAndStopsAfterThreeSends() {
        var ch = OtpChallenge.issue(t0, 0).getValue();
        assertThat(ch.canResend(t0.plusSeconds(29))).isFalse();
        assertThat(ch.canResend(t0.plusSeconds(30))).isTrue();
        var third = OtpChallenge.issue(t0, 2).getValue();
        assertThat(third.sends()).isEqualTo(3);
        assertThat(third.canResend(t0.plusSeconds(300))).isFalse();
    }

    @Test void survivesTheSessionNote() {
        var ch = OtpChallenge.issue(t0, 1).getValue().withFailedAttempt();
        assertThat(OtpChallenge.fromNote(ch.toNote())).isEqualTo(ch);
        assertThat(OtpChallenge.fromNote("junk")).isNull();
        assertThat(OtpChallenge.fromNote(null)).isNull();
    }

    @Test void phoneNumbers() {
        assertThat(IndianPhone.e164("98220 41112")).hasValue("+919822041112");
        assertThat(IndianPhone.e164("5822041112")).isEmpty();
        assertThat(IndianPhone.masked("+919822041112")).isEqualTo("+91 98xxxxx112");
    }
}
