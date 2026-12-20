package in.amracare.billing;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** DEV-040 EC-44 and EC-45: bill arithmetic, with property tests over random bills of 1 to 200 lines. */
class BillMathTest {
    static final BigDecimal[] RATES = {BigDecimal.ZERO, BigDecimal.valueOf(5), BigDecimal.valueOf(12), BigDecimal.valueOf(18)};

    @Test void aLineSplitsItsAmountIntoTaxableAndHalvesOfGst() {
        var l = BillMath.line(11800, BigDecimal.valueOf(18));          // ₹118 including 18%
        assertThat(l.taxable()).isEqualTo(10000);
        assertThat(l.cgst()).isEqualTo(900);
        assertThat(l.sgst()).isEqualTo(900);
        var odd = BillMath.line(1001, BigDecimal.valueOf(5));            // ₹10.01: taxable 953.33 → 953, GST 48 → 24 + 24
        assertThat(odd.taxable()).isEqualTo(953);
        assertThat(odd.cgst() + odd.sgst()).isEqualTo(48);
        var exempt = BillMath.line(30000, BigDecimal.ZERO);
        assertThat(exempt.taxable()).isEqualTo(30000);
        assertThat(exempt.cgst() + exempt.sgst()).isZero();
        var oddTax = BillMath.line(105, BigDecimal.valueOf(5));          // GST 5 paise: CGST 3, SGST 2
        assertThat(oddTax.cgst()).isEqualTo(3);
        assertThat(oddTax.sgst()).isEqualTo(2);
    }

    @Test void oneRoundOffToTheRupee() {
        assertThat(BillMath.roundOff(12549)).isEqualTo(-49);
        assertThat(BillMath.roundOff(12550)).isEqualTo(50);
        assertThat(BillMath.roundOff(12500)).isZero();
        var t = BillMath.totals(List.of(BillMath.line(30000, BigDecimal.ZERO), BillMath.line(1050, BigDecimal.valueOf(12)), BillMath.line(1999, BigDecimal.valueOf(18))));
        assertThat(t.total()).isEqualTo(33049);
        assertThat(t.roundOff()).isEqualTo(-49);
        assertThat(t.payable()).isEqualTo(33000);
        assertThat(t.summary()).extracting(BillMath.RateRow::rate).containsExactly(new BigDecimal("0"), new BigDecimal("12"), new BigDecimal("18"));
    }

    @Test void linesAreChecked() {
        assertThat(BillMath.amount(3, 15000, 5000)).isEqualTo(40000);
        assertThatThrownBy(() -> BillMath.amount(1, 100, 101)).hasMessageContaining("discount");
        assertThatThrownBy(() -> BillMath.amount(0, 100, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    /** Property: for random bills of 1 to 200 lines, every invariant of EC-44 and EC-45 holds. */
    @Test void randomBillsAlwaysAddUp() {
        Random random = new Random(20261220);
        for (int bill = 0; bill < 2000; bill++) {
            int n = 1 + random.nextInt(200);
            List<BillMath.Line> lines = new ArrayList<>();
            long expected = 0;
            for (int i = 0; i < n; i++) {
                int qty = 1 + random.nextInt(20);
                long price = random.nextInt(5) == 0 ? random.nextInt(100) : random.nextInt(500_000);   // sometimes tiny prices
                long gross = price * qty;
                long discount = random.nextInt(4) == 0 ? (long) (random.nextDouble() * gross) : 0;
                long amount = BillMath.amount(qty, price, discount);
                BigDecimal rate = RATES[random.nextInt(RATES.length)];
                var l = BillMath.line(amount, rate);
                // each line: parts add up exactly, nothing negative, the halves differ by at most a paisa, taxable within half a paisa of exact
                assertThat(l.taxable() + l.cgst() + l.sgst()).isEqualTo(amount);
                assertThat(l.taxable()).isNotNegative();
                assertThat(l.cgst() - l.sgst()).isBetween(0L, 1L);
                BigDecimal exact = BigDecimal.valueOf(amount).multiply(BigDecimal.valueOf(100)).divide(BigDecimal.valueOf(100).add(rate), 10, java.math.RoundingMode.HALF_UP);
                assertThat(exact.subtract(BigDecimal.valueOf(l.taxable())).abs()).isLessThanOrEqualTo(new BigDecimal("0.5"));
                lines.add(l);
                expected += amount;
            }
            var t = BillMath.totals(lines);
            assertThat(t.total()).isEqualTo(expected);
            assertThat(t.roundOff()).isBetween(-49L, 50L);
            assertThat(t.payable() % 100).isZero();
            assertThat(t.payable()).isEqualTo(t.total() + t.roundOff());
            assertThat(t.summary().stream().mapToLong(BillMath.RateRow::amount).sum()).isEqualTo(t.total());
            for (var r : t.summary()) assertThat(r.taxable() + r.cgst() + r.sgst()).isEqualTo(r.amount());
            assertThat(t.summary()).extracting(BillMath.RateRow::rate).doesNotHaveDuplicates();
        }
    }

    @Test void aCreditNoteSharesItsAmountOverTheBillsRates() {
        var bill = List.of(new BillMath.RateRow(new BigDecimal("0"), 30000, 0, 0, 30000), new BillMath.RateRow(new BigDecimal("18"), 5932, 534, 534, 7000));
        var c = BillMath.creditSplit(bill, 3700);   // 10% of ₹370
        assertThat(c).extracting(BillMath.RateRow::amount).containsExactly(3000L, 700L);
        assertThat(c.get(1).taxable() + c.get(1).cgst() + c.get(1).sgst()).isEqualTo(700);
        assertThat(BillMath.creditSplit(bill, 1)).extracting(BillMath.RateRow::amount).containsExactly(1L);
        assertThatThrownBy(() -> BillMath.creditSplit(bill, 37001)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BillMath.creditSplit(bill, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void randomCreditNotesAlwaysAddUpAndNeverExceedARate() {
        var rnd = new Random(42);
        BigDecimal[] rates = {new BigDecimal("0"), new BigDecimal("5"), new BigDecimal("12"), new BigDecimal("18"), new BigDecimal("28")};
        for (int run = 0; run < 3000; run++) {
            List<BillMath.RateRow> bill = new ArrayList<>();
            for (BigDecimal r : rates) if (rnd.nextBoolean()) {
                var l = BillMath.line(1 + rnd.nextInt(500_000), r);
                bill.add(new BillMath.RateRow(l.rate(), l.taxable(), l.cgst(), l.sgst(), l.amount()));
            }
            if (bill.isEmpty()) continue;
            long total = bill.stream().mapToLong(BillMath.RateRow::amount).sum();
            long credit = 1 + (long) (rnd.nextDouble() * total);
            credit = Math.min(credit, total);
            var c = BillMath.creditSplit(bill, credit);
            assertThat(c.stream().mapToLong(BillMath.RateRow::amount).sum()).isEqualTo(credit);
            for (var row : c) {
                assertThat(row.taxable() + row.cgst() + row.sgst()).isEqualTo(row.amount());
                var orig = bill.stream().filter(b -> b.rate().compareTo(row.rate()) == 0).findFirst().orElseThrow();
                assertThat(row.amount()).isLessThanOrEqualTo(orig.amount());
            }
        }
    }
}
