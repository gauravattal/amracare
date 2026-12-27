package in.amracare.payroll;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.Month;
import java.time.YearMonth;

/**
 * DEV-079 (handbook 9bd): one month's payslip. Pure; money in paise; tested against hand calculations in PayrollMathTest.
 * <ul>
 * <li>EC-53 proration: payable days are the days employed in the month (joining day to leaving day, both counted); each
 * component is paid payable days / divisor, the divisor being the days in the month (CALENDAR) or 30 (FIXED_30, where a
 * full month is 30 of 30).</li>
 * <li>PF (EPF employee share): 12% of the basic paid, on at most the ₹15,000 wage ceiling.</li>
 * <li>ESI (employee share): 0.75% of the gross paid, when the full monthly gross is ₹21,000 or less.</li>
 * <li>Professional tax, Maharashtra: men ₹175 above ₹7,500 to ₹10,000 and ₹200 above ₹10,000; women ₹200 above
 * ₹25,000; ₹300 instead of ₹200 in February (the gross paid that month).</li>
 * <li>TDS on salary, new regime (default): the year's salary projected as twelve full months, less the ₹75,000 standard
 * deduction, taxed by the slabs (nil to ₹4 lakh, 5% to 8, 10% to 12, 15% to 16, 20% to 20, 25% to 24, then 30%); no tax
 * up to ₹12 lakh taxable (rebate) and, just above, never more than the income above ₹12 lakh (marginal relief); 4%
 * cess; a twelfth each month, rounded to the rupee.</li>
 * </ul>
 */
final class PayrollMath {
    private PayrollMath() {}

    enum Proration { CALENDAR, FIXED_30 }

    enum Sex { MALE, FEMALE }

    record Rules(Proration proration, boolean pf, boolean esi, boolean pt, boolean tds) {}

    record Slip(int daysInMonth, int divisor, int payableDays, long basic, long hra, long other, long gross, long pf, long esi, long pt, long tds, long net) {}

    static final long PF_CEILING = 1_500_000, ESI_CEILING = 2_100_000, STANDARD_DEDUCTION = 7_500_000, REBATE_LIMIT = 120_000_000;

    /** Days employed in the month, or 0 when not employed at all. */
    static int payableDays(YearMonth month, LocalDate joined, LocalDate left) {
        LocalDate from = joined.isAfter(month.atDay(1)) ? joined : month.atDay(1);
        LocalDate to = left != null && left.isBefore(month.atEndOfMonth()) ? left : month.atEndOfMonth();
        return to.isBefore(from) ? 0 : (int) (to.toEpochDay() - from.toEpochDay() + 1);
    }

    static Slip slip(YearMonth month, LocalDate joined, LocalDate left, long basic, long hra, long other, Sex sex, Rules r) {
        int days = month.lengthOfMonth();
        int employed = payableDays(month, joined, left);
        int divisor = r.proration() == Proration.CALENDAR ? days : 30;
        int payable = r.proration() == Proration.FIXED_30 && employed == days ? 30 : Math.min(employed, divisor);
        long b = share(basic, payable, divisor), h = share(hra, payable, divisor), o = share(other, payable, divisor);
        long gross = b + h + o, fullGross = basic + hra + other;
        long pf = r.pf() ? percent(Math.min(b, PF_CEILING), 1200) : 0;
        long esi = r.esi() && fullGross <= ESI_CEILING ? ceilRupee(percent(gross, 75)) : 0;
        long pt = r.pt() ? professionalTax(gross, sex, month.getMonth()) : 0;
        long tds = r.tds() ? monthlyTds(fullGross) : 0;
        return new Slip(days, divisor, payable, b, h, o, gross, pf, esi, pt, tds, gross - pf - esi - pt - tds);
    }

    static long share(long monthly, int payable, int divisor) {
        return BigDecimal.valueOf(monthly).multiply(BigDecimal.valueOf(payable)).divide(BigDecimal.valueOf(divisor), 0, RoundingMode.HALF_UP).longValueExact();
    }

    /** basis points of an amount, rounded to the rupee (PF is rounded to the rupee). */
    static long percent(long paise, int bp) {
        return BigDecimal.valueOf(paise).multiply(BigDecimal.valueOf(bp)).divide(BigDecimal.valueOf(1_000_000), 0, RoundingMode.HALF_UP).longValueExact() * 100;
    }

    /** ESI is rounded up to the next rupee. */
    static long ceilRupee(long paise) { return (paise + 99) / 100 * 100; }

    static long professionalTax(long gross, Sex sex, Month month) {
        long full = month == Month.FEBRUARY ? 30_000 : 20_000;
        if (sex == Sex.FEMALE) return gross > 2_500_000 ? full : 0;
        if (gross > 1_000_000) return full;
        return gross > 750_000 ? 17_500 : 0;
    }

    /** The year's tax under the new regime on a taxable income (paise), with rebate, marginal relief and cess. */
    static long annualTax(long taxable) {
        long[][] slabs = {{40_000_000, 0}, {80_000_000, 500}, {120_000_000, 1000}, {160_000_000, 1500}, {200_000_000, 2000}, {240_000_000, 2500}, {Long.MAX_VALUE, 3000}};
        long tax = 0, lower = 0;
        for (long[] s : slabs) {
            if (taxable <= lower) break;
            long upper = Math.min(taxable, s[0]);
            tax += BigDecimal.valueOf(upper - lower).multiply(BigDecimal.valueOf(s[1])).divide(BigDecimal.valueOf(10_000), 0, RoundingMode.HALF_UP).longValueExact();
            lower = s[0];
        }
        if (taxable <= REBATE_LIMIT) tax = 0;
        else tax = Math.min(tax, taxable - REBATE_LIMIT);   // marginal relief just above ₹12 lakh
        return BigDecimal.valueOf(tax).multiply(BigDecimal.valueOf(104)).divide(BigDecimal.valueOf(100), 0, RoundingMode.HALF_UP).longValueExact();
    }

    static long monthlyTds(long fullMonthlyGross) {
        long taxable = Math.max(0, fullMonthlyGross * 12 - STANDARD_DEDUCTION);
        long perMonth = BigDecimal.valueOf(annualTax(taxable)).divide(BigDecimal.valueOf(12), 0, RoundingMode.HALF_UP).longValueExact();
        return BigDecimal.valueOf(perMonth).movePointLeft(2).setScale(0, RoundingMode.HALF_UP).movePointRight(2).longValueExact();
    }
}
