package in.amracare.pharmacy;

import in.amracare.shared.Money;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * DEV-034 strip and loose units, without Spring or a database (handbook 9q). Every stock quantity is kept in the
 * item's base unit (a tablet, a capsule, a bottle…). A pack holds a whole number of base units (a strip of 10, a box
 * of 10 strips = 100). Prices: the MRP is printed on one pack of a batch; a loose unit costs MRP ÷ units rounded
 * down to the paisa, and whole packs cost exactly their MRP, so a sale never goes above the printed MRP.
 */
public final class PackMath {
    private PackMath() {}

    public record Pack(String name, int units) {
        public Pack { if (units < 1) throw new IllegalArgumentException("a pack holds at least one unit"); }
    }

    /** One line of a breakdown: so many of a pack, or (pack null) so many loose base units. */
    public record Part(Pack pack, long count) {}

    /** qty packs → base units (exact; overflow is an error). */
    public static long toUnits(long qty, Pack pack) {
        if (qty < 0) throw new IllegalArgumentException("negative quantity");
        return Math.multiplyExact(qty, pack.units());
    }

    /** Base units as the fewest packs, largest first, then loose units: 146 tablets → 1 box, 4 strips, 6 tablets. */
    public static List<Part> breakdown(long units, List<Pack> packs) {
        if (units < 0) throw new IllegalArgumentException("negative quantity");
        List<Part> out = new ArrayList<>();
        long left = units;
        for (Pack p : packs.stream().filter(p -> p.units() > 1).sorted(Comparator.comparingInt(Pack::units).reversed()).toList()) {
            long n = left / p.units();
            if (n > 0) { out.add(new Part(p, n)); left -= n * p.units(); }
        }
        if (left > 0 || out.isEmpty()) out.add(new Part(null, left));
        return out;
    }

    /**
     * Whether this many base units can be sold or moved: always when the item allows loose units (tablets cut from a
     * strip); otherwise only whole smallest packs (a syrup bottle is never opened for sale).
     */
    public static boolean whole(long units, boolean allowLoose, List<Pack> packs) {
        if (allowLoose) return true;
        int smallest = packs.stream().mapToInt(Pack::units).min().orElse(1);
        return units % smallest == 0;
    }

    /** One base unit's price: MRP ÷ units in the MRP's pack, rounded down to the paisa. */
    public static Money unitPrice(Money mrp, int mrpPackUnits) {
        if (mrpPackUnits < 1) throw new IllegalArgumentException("pack units");
        return new Money(Math.floorDiv(mrp.paise(), mrpPackUnits));
    }

    /** The price of so many base units: whole MRP packs at their MRP, the rest at the loose unit price. Never above MRP. */
    public static Money price(long units, Money mrp, int mrpPackUnits) {
        long packs = units / mrpPackUnits, loose = units % mrpPackUnits;
        return mrp.times(packs).plus(unitPrice(mrp, mrpPackUnits).times(loose));
    }

    /** EC-27: a charge for so many units of a batch is allowed only up to {@link #price}, the most its MRP allows. */
    public static boolean withinMrp(long units, Money charged, Money mrp, int mrpPackUnits) {
        return !charged.isNegative() && charged.compareTo(price(units, mrp, mrpPackUnits)) <= 0;
    }
}
