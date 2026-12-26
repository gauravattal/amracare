package in.amracare.ipd;

import in.amracare.billing.Bills.IpdLine;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** DEV-060: the final bill's stay lines (handbook 9at). */
class FinalBillLinesTest {
    static final UUID GEN = UUID.randomUUID(), ICU = UUID.randomUUID(), GLOVES = UUID.randomUUID();
    static FinalBillLines.Charge bed(UUID cls, String name, long paise) {
        return new FinalBillLines.Charge(UUID.randomUUID(), ChargeDtos.ChargeKind.BED, name, cls, 1, paise, BigDecimal.ZERO, null);
    }
    static FinalBillLines.Charge gloves(long units, long paise) {
        return new FinalBillLines.Charge(UUID.randomUUID(), ChargeDtos.ChargeKind.CONSUMABLE, "Gloves", GLOVES, units, paise, new BigDecimal("12.00"), "4015");
    }

    @Test void bedDaysAndItemsAtOnePriceAreOneLineEach() {
        var lines = FinalBillLines.without(List.of(gloves(4, 2000), bed(GEN, "General", 150000), bed(GEN, "General", 150000), bed(ICU, "ICU", 500000),
            gloves(2, 1000), gloves(3, 1000)));
        assertThat(lines).containsExactly(
            new IpdLine("Bed charges · General (per day)", null, 2, 150000, BigDecimal.ZERO),
            new IpdLine("Bed charges · ICU (per day)", null, 1, 500000, BigDecimal.ZERO),
            new IpdLine("Gloves", "4015", 6, 500, new BigDecimal("12")),
            new IpdLine("Gloves (3 units)", "4015", 1, 1000, new BigDecimal("12.00")));
    }

    @Test void aPackageIsOneLineAndWhatLiesOutsideItFollows() {
        var day4 = bed(GEN, "General", 150000);
        var g = gloves(6, 3000);
        var lines = FinalBillLines.with(new FinalBillLines.PackageTerms("Appendectomy", 2000000, BigDecimal.ZERO, "999312"),
            List.of(bed(GEN, "General", 150000), day4, g), Map.of(day4.id(), 150000L, g.id(), 1000L));
        assertThat(lines).containsExactly(
            new IpdLine("Package · Appendectomy", "999312", 1, 2000000, BigDecimal.ZERO),
            new IpdLine("Bed day outside the package · General", null, 1, 150000, BigDecimal.ZERO),
            new IpdLine("Outside the package · Gloves", "4015", 1, 1000, new BigDecimal("12.00")));
    }
}
