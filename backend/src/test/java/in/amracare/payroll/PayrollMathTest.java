package in.amracare.payroll;

import in.amracare.payroll.PayrollMath.*;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.Month;
import java.time.YearMonth;

import static org.assertj.core.api.Assertions.assertThat;

/** DEV-079 done-when: EC-53 (joins or leaves mid-month: pay prorated by the working-days rule) and the deductions, by hand. */
class PayrollMathTest {
    static final Rules ALL_CAL = new Rules(Proration.CALENDAR, true, true, true, true);
    static final Rules ALL_30 = new Rules(Proration.FIXED_30, true, true, true, true);
    static final YearMonth MARCH = YearMonth.of(2028, 3), FEB = YearMonth.of(2028, 2);

    @Test void ec53AJoinerMidMonthIsPaidForTheDaysEmployed() {
        // a nurse: basic ₹12,000, HRA ₹4,800, other ₹1,200 = ₹18,000; joins 10 March: 22 of 31 days
        Slip s = PayrollMath.slip(MARCH, LocalDate.of(2028, 3, 10), null, 1_200_000, 480_000, 120_000, Sex.FEMALE, ALL_CAL);
        assertThat(s.payableDays()).isEqualTo(22);
        assertThat(s.divisor()).isEqualTo(31);
        assertThat(s.basic()).isEqualTo(851_613);           // 12,000 × 22 / 31 = 8,516.129 → ₹8,516.13
        assertThat(s.hra()).isEqualTo(340_645);             // 4,800 × 22 / 31 = 3,406.45
        assertThat(s.other()).isEqualTo(85_161);            // 1,200 × 22 / 31 = 851.61
        assertThat(s.gross()).isEqualTo(1_277_419);         // ₹12,774.19
        assertThat(s.pf()).isEqualTo(102_200);              // 12% of 8,516.13 = 1,021.94 → ₹1,022
        assertThat(s.esi()).isEqualTo(9_600);               // 0.75% of 12,774.19 = 95.81 → up to ₹96 (full gross ₹18,000 ≤ ₹21,000)
        assertThat(s.pt()).isZero();                        // a woman under ₹25,000
        assertThat(s.tds()).isZero();                       // ₹2.16 lakh a year: no tax
        assertThat(s.net()).isEqualTo(1_165_619);           // 12,774.19 − 1,022 − 96 = ₹11,656.19
        // the same with 30 days a month: 22 of 30
        Slip t = PayrollMath.slip(MARCH, LocalDate.of(2028, 3, 10), null, 1_200_000, 480_000, 120_000, Sex.FEMALE, ALL_30);
        assertThat(t.payableDays()).isEqualTo(22);
        assertThat(t.basic()).isEqualTo(880_000);           // 12,000 × 22 / 30
    }

    @Test void aLeaverIsPaidToTheLastDayAndAFullMonthIsThirtyOfThirty() {
        Slip s = PayrollMath.slip(MARCH, LocalDate.of(2027, 6, 1), LocalDate.of(2028, 3, 15), 3_000_000, 0, 0, Sex.MALE, ALL_CAL);
        assertThat(s.payableDays()).isEqualTo(15);
        assertThat(s.basic()).isEqualTo(1_451_613);         // 30,000 × 15 / 31
        Slip full = PayrollMath.slip(FEB, LocalDate.of(2027, 6, 1), null, 3_000_000, 0, 0, Sex.MALE, ALL_30);
        assertThat(full.payableDays()).isEqualTo(30);
        assertThat(full.basic()).isEqualTo(3_000_000);
        assertThat(PayrollMath.payableDays(MARCH, LocalDate.of(2028, 4, 1), null)).isZero();
    }

    @Test void deductionsByHand() {
        // a doctor on ₹1,50,000 (basic ₹90,000): PF on the ₹15,000 ceiling = ₹1,800; no ESI; PT ₹300 in February
        Slip s = PayrollMath.slip(FEB, LocalDate.of(2027, 6, 1), null, 9_000_000, 4_500_000, 1_500_000, Sex.MALE, ALL_CAL);
        assertThat(s.pf()).isEqualTo(180_000);
        assertThat(s.esi()).isZero();
        assertThat(s.pt()).isEqualTo(30_000);
        // TDS: ₹18 lakh − ₹75,000 = ₹17,25,000 taxable: 0 + 20,000 (4–8 lakh at 5%) + 40,000 (8–12 at 10%) + 60,000 (12–16 at 15%)
        // + 25,000 (1,25,000 at 20%) = ₹1,45,000; + 4% cess = ₹1,50,800; ÷ 12 = ₹12,566.67 → ₹12,567 a month
        assertThat(PayrollMath.annualTax(172_500_000)).isEqualTo(15_080_000);
        assertThat(s.tds()).isEqualTo(1_256_700);
        assertThat(s.net()).isEqualTo(15_000_000 - 180_000 - 30_000 - 1_256_700);
        // the rebate: ₹12 lakh taxable pays nothing; ₹12,10,000 pays at most the ₹10,000 above it (+4%)
        assertThat(PayrollMath.annualTax(120_000_000)).isZero();
        assertThat(PayrollMath.annualTax(121_000_000)).isEqualTo(1_040_000);
        // professional tax slabs for men
        assertThat(PayrollMath.professionalTax(750_000, Sex.MALE, Month.MARCH)).isZero();
        assertThat(PayrollMath.professionalTax(900_000, Sex.MALE, Month.MARCH)).isEqualTo(17_500);
        assertThat(PayrollMath.professionalTax(1_100_000, Sex.MALE, Month.MARCH)).isEqualTo(20_000);
        assertThat(PayrollMath.professionalTax(2_600_000, Sex.FEMALE, Month.FEBRUARY)).isEqualTo(30_000);
    }
}
