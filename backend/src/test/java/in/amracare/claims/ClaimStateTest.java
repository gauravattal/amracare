package in.amracare.claims;

import in.amracare.claims.ClaimTrackerDtos.ClaimStatus;
import in.amracare.claims.ClaimTrackerDtos.DeductionReason;
import in.amracare.claims.ClaimTrackerDtos.EventKind;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** DEV-073: where a claim stands from its events (handbook 9ax). */
class ClaimStateTest {
    static ClaimState.E e(EventKind k, Long amount, UUID answers, ClaimState.D... d) {
        return new ClaimState.E(UUID.randomUUID(), k, amount, k == EventKind.SUBMITTED ? "CL-1" : null, k == EventKind.QUERY ? LocalDate.of(2027, 1, 5) : null,
            answers, List.of(d));
    }

    @Test void aClaimGoesFromSubmissionThroughAQueryToAPartSettlementAndIsClosedByAWriteOff() {
        List<ClaimState.E> ev = new ArrayList<>();
        assertThat(ClaimState.of(400000, ev).status()).isEqualTo(ClaimStatus.TO_SUBMIT);
        ev.add(e(EventKind.SUBMITTED, null, null));
        assertThat(ClaimState.of(400000, ev).status()).isEqualTo(ClaimStatus.SUBMITTED);
        var q = e(EventKind.QUERY, null, null);
        ev.add(q);
        var s = ClaimState.of(400000, ev);
        assertThat(s.status()).isEqualTo(ClaimStatus.QUERY);
        assertThat(s.openQuery()).isEqualTo(q.id());
        ev.add(e(EventKind.QUERY_ANSWERED, null, q.id()));
        ev.add(e(EventKind.ENHANCED, 420000L, null));
        ev.add(e(EventKind.SETTLED, 350000L, null, new ClaimState.D(DeductionReason.TDS, 10000), new ClaimState.D(DeductionReason.NON_PAYABLE_ITEMS, 40000)));
        s = ClaimState.of(400000, ev);
        assertThat(s.status()).isEqualTo(ClaimStatus.PARTLY_SETTLED);
        assertThat(s.claimed()).isEqualTo(420000);
        assertThat(s.tds()).isEqualTo(10000);
        assertThat(s.deducted()).isEqualTo(40000);
        assertThat(s.outstanding()).isEqualTo(60000);     // the deduction stays until moved or written off; TDS does not
        ev.add(e(EventKind.TO_PATIENT, 30000L, null));
        var ask = e(EventKind.WRITE_OFF_ASKED, 30000L, null);
        ev.add(ask);
        s = ClaimState.of(400000, ev);
        assertThat(s.writeOffWaiting()).isEqualTo(30000);
        assertThat(s.outstanding()).isEqualTo(30000);    // asked is not yet written off
        ev.add(e(EventKind.WRITE_OFF_APPROVED, null, ask.id()));
        s = ClaimState.of(400000, ev);
        assertThat(s.status()).isEqualTo(ClaimStatus.CLOSED);
        assertThat(s.outstanding()).isZero();
        assertThat(s.writtenOff()).isEqualTo(30000);
    }

    @Test void aRejectionClosesAnOpenQueryAndAnAppealReopensTheClaim() {
        List<ClaimState.E> ev = new ArrayList<>(List.of(e(EventKind.SUBMITTED, null, null), e(EventKind.QUERY, null, null), e(EventKind.REJECTED, null, null)));
        var s = ClaimState.of(200000, ev);
        assertThat(s.status()).isEqualTo(ClaimStatus.REJECTED);
        assertThat(s.openQuery()).isNull();
        ev.add(e(EventKind.APPEALED, null, null));
        assertThat(ClaimState.of(200000, ev).status()).isEqualTo(ClaimStatus.SUBMITTED);
        ev.add(e(EventKind.REJECTED, null, null));
        var ask = e(EventKind.WRITE_OFF_ASKED, 200000L, null);
        ev.add(ask);
        ev.add(e(EventKind.WRITE_OFF_REFUSED, null, ask.id()));
        s = ClaimState.of(200000, ev);
        assertThat(s.status()).isEqualTo(ClaimStatus.REJECTED);
        assertThat(s.writeOffAsk()).isNull();
        ev.add(e(EventKind.TO_PATIENT, 200000L, null));
        assertThat(ClaimState.of(200000, ev).status()).isEqualTo(ClaimStatus.CLOSED);
    }

    @Test void receivablesAgeFromTheDaySent() {   // DEV-074
        assertThat(Receivables.bucket(null)).isEqualTo(ClaimTrackerDtos.AgeBucket.NOT_SENT);
        assertThat(Receivables.bucket(0)).isEqualTo(ClaimTrackerDtos.AgeBucket.D0_30);
        assertThat(Receivables.bucket(30)).isEqualTo(ClaimTrackerDtos.AgeBucket.D0_30);
        assertThat(Receivables.bucket(31)).isEqualTo(ClaimTrackerDtos.AgeBucket.D31_60);
        assertThat(Receivables.bucket(90)).isEqualTo(ClaimTrackerDtos.AgeBucket.D61_90);
        assertThat(Receivables.bucket(180)).isEqualTo(ClaimTrackerDtos.AgeBucket.D91_180);
        assertThat(Receivables.bucket(181)).isEqualTo(ClaimTrackerDtos.AgeBucket.OVER_180);
    }
}
