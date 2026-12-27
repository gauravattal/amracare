package in.amracare.payout;

import in.amracare.payout.PayoutMath.Method;
import in.amracare.payout.PayoutMath.Rule;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** DEV-075: payout arithmetic against hand-made examples (handbook 9az). */
class PayoutMathTest {
    static final UUID DR = UUID.randomUUID(), OTHER = UUID.randomUUID(), ECG = UUID.randomUUID();
    static final LocalDate NOV = LocalDate.of(2027, 11, 1);

    static Rule r(UUID doctor, UUID item, String kind, Method m, Integer bp, Long paise, LocalDate from) {
        return new Rule(UUID.randomUUID(), doctor, item, kind, m, bp, paise, from);
    }

    @Test void theMostSpecificRuleInForceWins() {
        var anyone = r(null, null, null, Method.PERCENT, 3000, null, NOV);
        var anyConsult = r(null, null, "CONSULTATION", Method.PERCENT, 4000, null, NOV);
        var hers = r(DR, null, null, Method.PERCENT, 5000, null, NOV);
        var herConsult = r(DR, null, "CONSULTATION", Method.PERCENT, 6000, null, NOV);
        var herConsultLater = r(DR, null, "CONSULTATION", Method.PERCENT, 5500, null, NOV.plusDays(20));
        var herEcg = r(DR, ECG, null, Method.FIXED, null, 10_000L, NOV);
        var rules = List.of(anyone, anyConsult, hers, herConsult, herConsultLater, herEcg);
        assertThat(PayoutMath.ruleFor(rules, DR, UUID.randomUUID(), "CONSULTATION", NOV.plusDays(5))).contains(herConsult);
        assertThat(PayoutMath.ruleFor(rules, DR, UUID.randomUUID(), "CONSULTATION", NOV.plusDays(20))).contains(herConsultLater);
        assertThat(PayoutMath.ruleFor(rules, DR, ECG, "PROCEDURE", NOV)).contains(herEcg);
        assertThat(PayoutMath.ruleFor(rules, DR, UUID.randomUUID(), "LAB", NOV)).contains(hers);
        assertThat(PayoutMath.ruleFor(rules, OTHER, UUID.randomUUID(), "CONSULTATION", NOV)).contains(anyConsult);
        assertThat(PayoutMath.ruleFor(rules, OTHER, UUID.randomUUID(), "LAB", NOV)).contains(anyone);
        assertThat(PayoutMath.ruleFor(rules, OTHER, UUID.randomUUID(), "LAB", NOV.minusDays(1))).isEmpty();
    }

    @Test void whatALineEarnsWhenPaidInFull() {
        assertThat(PayoutMath.full(r(DR, null, null, Method.PERCENT, 6000, null, NOV), 1, 30_000, false)).isEqualTo(18_000);
        assertThat(PayoutMath.full(r(DR, null, null, Method.PERCENT, 3333, null, NOV), 1, 10_001, false)).isEqualTo(3_333);   // rounded down
        assertThat(PayoutMath.full(r(DR, ECG, null, Method.FIXED, null, 10_000L, NOV), 2, 50_000, false)).isEqualTo(20_000);
        assertThat(PayoutMath.full(r(DR, ECG, null, Method.FIXED, null, 10_000L, NOV), 3, 15_000, false)).isEqualTo(15_000);  // never more than the line
        assertThat(PayoutMath.full(r(DR, null, null, Method.PER_VISIT, null, 25_000L, NOV), 1, 30_000, true)).isEqualTo(25_000);
        assertThat(PayoutMath.full(r(DR, null, null, Method.PER_VISIT, null, 25_000L, NOV), 1, 30_000, false)).isZero();
        assertThat(PayoutMath.full(r(DR, null, null, Method.NONE, null, null, NOV), 1, 30_000, false)).isZero();
        assertThat(PayoutMath.full(null, 1, 30_000, false)).isZero();
    }

    @Test void partPaymentPaysOutItsShareAndFullPaymentAllOfIt() {
        assertThat(PayoutMath.earned(18_000, 44_000, 88_000)).isEqualTo(9_000);
        assertThat(PayoutMath.earned(10_000, 1, 3)).isEqualTo(3_333);
        assertThat(PayoutMath.earned(10_000, 88_000, 88_000)).isEqualTo(10_000);
        assertThat(PayoutMath.earned(10_000, 0, 88_000)).isZero();
        assertThat(PayoutMath.earned(10_000, 5, 0)).isEqualTo(10_000);
        assertThat(PayoutMath.earned(9_999_999_999L, 9_999_999_999L - 1, 9_999_999_999L)).isEqualTo(9_999_999_998L);   // no overflow
    }

    @Test void aLineGoesInThisMonthOrTheFirstOpenOneAfter() {
        assertThat(PayoutMath.month(LocalDate.of(2027, 12, 5), Set.of(NOV))).isEqualTo(LocalDate.of(2027, 12, 1));
        assertThat(PayoutMath.month(LocalDate.of(2027, 11, 30), Set.of(NOV))).isEqualTo(LocalDate.of(2027, 12, 1));
        assertThat(PayoutMath.month(LocalDate.of(2027, 11, 30), Set.of(NOV, NOV.plusMonths(1)))).isEqualTo(LocalDate.of(2028, 1, 1));
    }
}
