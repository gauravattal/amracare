package in.amracare.payout;

import java.time.LocalDate;

/**
 * DEV-076: a doctor's monthly statement (handbook 9ba). Pure; money in paise. TDS on professional fees applies to
 * visiting consultants once the tax year's fees pass the threshold, on the whole year's fees (what was not deducted
 * before is deducted now), rounded to the nearest rupee; it is never given back by a later statement. A month that
 * ends below zero (more given back than earned) pays nothing and carries the balance to the next statement.
 * Tested against hand-made examples in StatementMathTest.
 */
final class StatementMath {
    private StatementMath() {}

    enum Engagement { VISITING, EMPLOYEE }

    record Setting(int rateBp, int noPanRateBp, long thresholdPaise) {}

    record Result(int rateBp, long yearEarned, long tds, long yearTds, long payable, long carriedOut) {}

    static Result of(long earned, long yearEarnedBefore, long yearTdsBefore, long carriedIn, Engagement engagement, boolean hasPan, Setting s) {
        long yearEarned = yearEarnedBefore + earned;
        int rate = engagement == Engagement.EMPLOYEE ? 0 : hasPan ? s.rateBp() : s.noPanRateBp();
        long dueToDate = engagement == Engagement.VISITING && yearEarned > s.thresholdPaise() ? roundToRupee(yearEarned * rate, 10_000) : 0;
        long tds = Math.max(0, dueToDate - yearTdsBefore);
        long left = earned + carriedIn - tds;
        return new Result(rate, yearEarned, tds, yearTdsBefore + tds, Math.max(0, left), Math.min(0, left));
    }

    /** numerator / divisor paise, rounded to the nearest rupee (half up). */
    static long roundToRupee(long numerator, long divisor) {
        java.math.BigDecimal paise = java.math.BigDecimal.valueOf(numerator).divide(java.math.BigDecimal.valueOf(divisor), 4, java.math.RoundingMode.HALF_UP);
        return paise.movePointLeft(2).setScale(0, java.math.RoundingMode.HALF_UP).movePointRight(2).longValueExact();
    }

    /** The first day of the Indian tax year (April to March) the month falls in. */
    static LocalDate taxYearStart(LocalDate month) {
        return LocalDate.of(month.getMonthValue() >= 4 ? month.getYear() : month.getYear() - 1, 4, 1);
    }
}
