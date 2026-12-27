package in.amracare.payout;

import in.amracare.payout.StatementMath.Engagement;
import in.amracare.payout.StatementMath.Result;
import in.amracare.payout.StatementMath.Setting;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

/** DEV-076 done-when: the statement matches a hand-calculated sample (handbook 9ba). Money in paise. */
class StatementMathTest {
    static final Setting LAW = new Setting(1000, 2000, 5_000_000);   // 10%, 20% without PAN, ₹50,000 a tax year

    @Test void aVisitingConsultantAcrossTheThresholdByHand() {
        // April ₹30,000: the year is at ₹30,000, below ₹50,000: no TDS, ₹30,000 payable
        Result apr = StatementMath.of(3_000_000, 0, 0, 0, Engagement.VISITING, true, LAW);
        assertThat(apr).isEqualTo(new Result(1000, 3_000_000, 0, 0, 3_000_000, 0));
        // May ₹25,000: the year is at ₹55,000, over: 10% of ₹55,000 = ₹5,500 deducted now (April's share too); ₹19,500 payable
        Result may = StatementMath.of(2_500_000, apr.yearEarned(), apr.yearTds(), 0, Engagement.VISITING, true, LAW);
        assertThat(may).isEqualTo(new Result(1000, 5_500_000, 550_000, 550_000, 1_950_000, 0));
        // June ₹12,345.67: the year ₹67,345.67, 10% = ₹6,734.567, rounded ₹6,735, less ₹5,500 = ₹1,235; ₹11,110.67 payable
        Result jun = StatementMath.of(1_234_567, may.yearEarned(), may.yearTds(), 0, Engagement.VISITING, true, LAW);
        assertThat(jun).isEqualTo(new Result(1000, 6_734_567, 123_500, 673_500, 1_111_067, 0));
        // July: ₹2,000 given back on a refund, ₹500 earned: -₹1,500; no TDS back, nothing payable, -₹1,500 carried
        Result jul = StatementMath.of(-150_000, jun.yearEarned(), jun.yearTds(), 0, Engagement.VISITING, true, LAW);
        assertThat(jul).isEqualTo(new Result(1000, 6_584_567, 0, 673_500, 0, -150_000));
        // August ₹4,000 with -₹1,500 carried in: the year ₹69,845.67, 10% = ₹6,984.567 → ₹6,985, less ₹6,735 = ₹250;
        // ₹4,000 - ₹1,500 - ₹250 = ₹2,250 payable
        Result aug = StatementMath.of(400_000, jul.yearEarned(), jul.yearTds(), jul.carriedOut(), Engagement.VISITING, true, LAW);
        assertThat(aug).isEqualTo(new Result(1000, 6_984_567, 25_000, 698_500, 225_000, 0));
    }

    @Test void withoutAPanTheRateIsTwentyPercentAndEmployeesGoThroughPayroll() {
        assertThat(StatementMath.of(6_000_000, 0, 0, 0, Engagement.VISITING, false, LAW))
            .isEqualTo(new Result(2000, 6_000_000, 1_200_000, 1_200_000, 4_800_000, 0));
        assertThat(StatementMath.of(6_000_000, 0, 0, 0, Engagement.EMPLOYEE, true, LAW))
            .isEqualTo(new Result(0, 6_000_000, 0, 0, 6_000_000, 0));
        // exactly at the threshold is not over it
        assertThat(StatementMath.of(5_000_000, 0, 0, 0, Engagement.VISITING, true, LAW).tds()).isZero();
        assertThat(StatementMath.of(5_000_001, 0, 0, 0, Engagement.VISITING, true, LAW).tds()).isEqualTo(500_000);
    }

    @Test void theTaxYearRunsFromApril() {
        assertThat(StatementMath.taxYearStart(LocalDate.of(2028, 3, 1))).isEqualTo(LocalDate.of(2027, 4, 1));
        assertThat(StatementMath.taxYearStart(LocalDate.of(2028, 4, 1))).isEqualTo(LocalDate.of(2028, 4, 1));
        assertThat(StatementMath.roundToRupee(6_734_567L * 1000, 10_000)).isEqualTo(673_500);
        assertThat(StatementMath.roundToRupee(50_050, 1)).isEqualTo(50_100);   // ₹500.50 → ₹501
        assertThat(StatementMath.roundToRupee(50_049, 1)).isEqualTo(50_000);
    }
}
