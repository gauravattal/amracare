package in.amracare.ipd;

import in.amracare.ipd.ChargeDtos.ChargeKind;
import in.amracare.ipd.PackageSplit.Line;
import in.amracare.ipd.PackageSplit.Terms;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/** DEV-058 EC-41: what a package covers, what is outside it, and what the owner absorbs (handbook 9ar). */
class PackageSplitTest {
    static final UUID GEN = UUID.randomUUID(), ICU = UUID.randomUUID(), GLOVES = UUID.randomUUID(), SYRINGE = UUID.randomUUID();
    static int n;
    static Line bed(int day, UUID cls, long rupees) { return new Line(UUID.randomUUID(), ChargeKind.BED, day, cls, null, 1, rupees * 100, Instant.ofEpochSecond(1000L + day * 10)); }
    static Line used(UUID item, long units, long rupees) { return new Line(UUID.randomUUID(), ChargeKind.CONSUMABLE, null, null, item, units, rupees * 100, Instant.ofEpochSecond(2000L + ++n)); }
    // a 3-day package in General: ₹20,000, 10 pairs of gloves included, ₹500 of other consumables
    static final Terms THREE_DAYS = new Terms(2_000_000, 3, Set.of(GEN), 50_000, Map.of(GLOVES, 10L));

    @Test void ec41TheDaysBeyondThePackageAreThePatients() {
        var lines = List.of(bed(1, GEN, 1500), bed(2, GEN, 1500), bed(3, GEN, 1500), bed(4, GEN, 1500), bed(5, GEN, 1500));
        var r = PackageSplit.split(THREE_DAYS, lines, Set.of());
        assertThat(r.coveredPaise()).isEqualTo(450_000);
        assertThat(r.outsidePaise()).isEqualTo(300_000);                       // days 4 and 5
        assertThat(r.parts()).extracting(PackageSplit.Part::outsidePaise).containsExactly(0L, 0L, 0L, 150_000L, 150_000L);
        assertThat(r.totalPaise(THREE_DAYS.pricePaise())).isEqualTo(2_300_000);
    }

    @Test void aDearerBedThanThePackageNamesIsOutside() {
        var r = PackageSplit.split(THREE_DAYS, List.of(bed(1, GEN, 1500), bed(2, ICU, 6000)), Set.of());
        assertThat(r.parts()).extracting(PackageSplit.Part::outsidePaise).containsExactly(0L, 600_000L);
        var anyClass = new Terms(2_000_000, 3, Set.of(), 0, Map.of());
        assertThat(PackageSplit.split(anyClass, List.of(bed(2, ICU, 6000)), Set.of()).outsidePaise()).isZero();
    }

    @Test void ec41ExtraItemsBeyondTheIncludedAndTheAllowanceAreThePatients() {
        n = 0;
        var lines = List.of(used(GLOVES, 6, 30), used(GLOVES, 6, 30), used(SYRINGE, 10, 400), used(SYRINGE, 5, 200));
        var r = PackageSplit.split(THREE_DAYS, lines, Set.of());
        var p = r.parts();
        assertThat(p.get(0).coveredPaise()).isEqualTo(3000);                   // 6 of the 10 included
        assertThat(p.get(1).coveredPaise()).isEqualTo(2000 + 1000);            // 4 included (₹20), the other 2 (₹10) from the allowance
        assertThat(p.get(1).outsidePaise()).isZero();
        assertThat(p.get(2).coveredPaise()).isEqualTo(40_000);                 // ₹400 of the ₹490 allowance left
        assertThat(p.get(3).coveredPaise()).isEqualTo(9000);                   // ₹90 left, then outside
        assertThat(p.get(3).outsidePaise()).isEqualTo(11_000);
        assertThat(r.outsidePaise()).isEqualTo(11_000);
    }

    @Test void theOwnerAbsorbsALineOutsideThePackage() {
        Line day4 = bed(4, GEN, 1500), day5 = bed(5, GEN, 1500);
        var r = PackageSplit.split(THREE_DAYS, List.of(bed(1, GEN, 1500), day4, day5), Set.of(day4.id()));
        assertThat(r.absorbedPaise()).isEqualTo(150_000);
        assertThat(r.outsidePaise()).isEqualTo(150_000);
        assertThat(r.totalPaise(THREE_DAYS.pricePaise())).isEqualTo(2_150_000);
        // absorbing a covered line changes nothing
        Line day1 = bed(1, GEN, 1500);
        assertThat(PackageSplit.split(THREE_DAYS, List.of(day1), Set.of(day1.id())).absorbedPaise()).isZero();
    }

    @Test void inOrderOfUse() {
        Line late = new Line(UUID.randomUUID(), ChargeKind.CONSUMABLE, null, null, SYRINGE, 1, 50_000, Instant.ofEpochSecond(9000));
        Line early = new Line(UUID.randomUUID(), ChargeKind.CONSUMABLE, null, null, SYRINGE, 1, 50_000, Instant.ofEpochSecond(1000));
        var r = PackageSplit.split(THREE_DAYS, List.of(late, early), Set.of());
        assertThat(r.parts().get(0).line()).isEqualTo(early);
        assertThat(r.parts().get(0).coveredPaise()).isEqualTo(50_000);
        assertThat(r.parts().get(1).outsidePaise()).isEqualTo(50_000);
    }
}
