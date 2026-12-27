package in.amracare.payout;

import java.math.BigInteger;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** DEV-075: the pure arithmetic of payouts (handbook 9az). Money in paise. Tested in PayoutMathTest. */
final class PayoutMath {
    private PayoutMath() {}

    enum Method { PERCENT, FIXED, PER_VISIT, NONE }

    record Rule(UUID id, UUID doctorId, UUID chargeItemId, String chargeKind, Method method, Integer percentBp, Long amountPaise, LocalDate from) {}

    /** The rule in force for a doctor's line on a day: the most specific scope, then the latest date. */
    static Optional<Rule> ruleFor(List<Rule> rules, UUID doctor, UUID chargeItem, String kind, LocalDate on) {
        return rules.stream()
            .filter(r -> !r.from().isAfter(on))
            .filter(r -> r.doctorId() == null || r.doctorId().equals(doctor))
            .filter(r -> r.chargeItemId() == null || r.chargeItemId().equals(chargeItem))
            .filter(r -> r.chargeKind() == null || r.chargeKind().equals(kind))
            .max(Comparator.comparingInt((Rule r) -> r.doctorId() != null ? 1 : 0)
                .thenComparingInt(r -> r.chargeItemId() != null ? 2 : r.chargeKind() != null ? 1 : 0)
                .thenComparing(Rule::from));
    }

    /** What a line earns when its bill is paid in full: never more than the line before GST. */
    static long full(Rule r, int qty, long taxablePaise, boolean firstVisitLine) {
        if (r == null) return 0;
        long v = switch (r.method()) {
            case PERCENT -> BigInteger.valueOf(taxablePaise).multiply(BigInteger.valueOf(r.percentBp())).divide(BigInteger.valueOf(10_000)).longValueExact();
            case FIXED -> Math.multiplyExact(r.amountPaise(), qty);
            case PER_VISIT -> firstVisitLine ? r.amountPaise() : 0;
            case NONE -> 0;
        };
        return Math.min(v, taxablePaise);
    }

    /** The share of a basis earned with this much received on the bill (rounded down; all of it when paid in full). */
    static long earned(long full, long received, long payable) {
        if (full <= 0 || received <= 0) return 0;
        if (payable <= 0 || received >= payable) return full;
        return BigInteger.valueOf(full).multiply(BigInteger.valueOf(received)).divide(BigInteger.valueOf(payable)).longValueExact();
    }

    /** The month a new line goes in: this month, or the first after the closed ones (closed months never change). */
    static LocalDate month(LocalDate today, java.util.Set<LocalDate> closed) {
        LocalDate m = today.withDayOfMonth(1);
        while (closed.contains(m)) m = m.plusMonths(1);
        return m;
    }
}
