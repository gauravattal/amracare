package in.amracare.pharmacy;

import in.amracare.pharmacy.PackMath.Pack;
import in.amracare.pharmacy.PackMath.Part;
import in.amracare.shared.Money;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** DEV-034 done-when: strip and loose units convert correctly. */
class PackMathTest {
    static final Pack STRIP = new Pack("Strip", 10), BOX = new Pack("Box", 100), STRIP15 = new Pack("Strip", 15);

    @Test void packsBecomeBaseUnitsAndBack() {
        assertThat(PackMath.toUnits(3, STRIP)).isEqualTo(30);
        assertThat(PackMath.toUnits(2, BOX)).isEqualTo(200);
        assertThat(PackMath.breakdown(146, List.of(STRIP, BOX))).containsExactly(new Part(BOX, 1), new Part(STRIP, 4), new Part(null, 6));
        assertThat(PackMath.breakdown(40, List.of(STRIP, BOX))).containsExactly(new Part(STRIP, 4));
        assertThat(PackMath.breakdown(7, List.of(STRIP))).containsExactly(new Part(null, 7));
        assertThat(PackMath.breakdown(0, List.of(STRIP))).containsExactly(new Part(null, 0));
        assertThat(PackMath.breakdown(25, List.of())).containsExactly(new Part(null, 25));
        assertThatThrownBy(() -> PackMath.toUnits(Long.MAX_VALUE / 5, STRIP)).isInstanceOf(ArithmeticException.class);
        assertThatThrownBy(() -> new Pack("x", 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void looseUnitsOnlyWhereTheItemAllowsThem() {
        assertThat(PackMath.whole(7, true, List.of(STRIP))).isTrue();
        var bottle = new Pack("Bottle", 1);
        assertThat(PackMath.whole(3, false, List.of(bottle))).isTrue();
        assertThat(PackMath.whole(7, false, List.of(STRIP, BOX))).isFalse();
        assertThat(PackMath.whole(30, false, List.of(STRIP, BOX))).isTrue();
    }

    @Test void loosePricesAreMrpDividedAndNeverAboveMrp() {
        Money mrp = Money.parse("35.00");                          // a strip of 10 at ₹35
        assertThat(PackMath.unitPrice(mrp, 10)).isEqualTo(Money.parse("3.50"));
        assertThat(PackMath.price(10, mrp, 10)).isEqualTo(mrp);
        assertThat(PackMath.price(13, mrp, 10)).isEqualTo(Money.parse("45.50"));
        Money odd = Money.parse("100.00");                         // a strip of 15 at ₹100: 6.666… a tablet
        assertThat(PackMath.unitPrice(odd, STRIP15.units())).isEqualTo(Money.parse("6.66"));
        assertThat(PackMath.price(15, odd, 15)).as("a whole strip is exactly its MRP").isEqualTo(odd);
        assertThat(PackMath.price(14, odd, 15)).isEqualTo(Money.parse("93.24")).isLessThan(odd);
        assertThat(PackMath.price(31, odd, 15)).isEqualTo(Money.parse("206.66"));
        assertThat(PackMath.price(0, odd, 15)).isEqualTo(Money.ZERO);
    }

    @Test void aChargeNeverGoesAboveTheBatchMrp() {   // EC-27
        Money mrp = Money.parse("100.00");   // printed on a strip of 15
        assertThat(PackMath.withinMrp(15, Money.parse("100.00"), mrp, 15)).isTrue();
        assertThat(PackMath.withinMrp(15, Money.parse("100.01"), mrp, 15)).isFalse();
        assertThat(PackMath.withinMrp(14, Money.parse("93.24"), mrp, 15)).isTrue();
        assertThat(PackMath.withinMrp(14, Money.parse("93.25"), mrp, 15)).isFalse();
        assertThat(PackMath.withinMrp(1, Money.parse("-1"), mrp, 15)).isFalse();
    }
}
