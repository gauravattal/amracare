package in.amracare.ipd;

import java.time.Instant;
import java.util.*;

/**
 * DEV-058 (handbook 9ar, EC-41): which part of each live in-patient charge line a package covers. Pure.
 * <ul>
 *   <li>A bed day is covered when its day number is within the package's bed days and its bed class is one the
 *       package names (or the package names none). Otherwise it is outside: a longer stay, or a dearer bed.</li>
 *   <li>A consumable is covered first by the package's included items (per item, so many units, in the order used),
 *       then by its consumables allowance (rupees, in the order used); what is left is outside. A line can be part
 *       covered.</li>
 *   <li>What is outside is the patient's to pay, unless the owner approved that the hospital absorbs that line.</li>
 * </ul>
 * Live lines only: a reversed line and its reversal cancel each other and are left out.
 */
public final class PackageSplit {
    private PackageSplit() {}

    public record Terms(long pricePaise, int bedDays, Set<UUID> bedClassIds, long allowancePaise, Map<UUID, Long> items) {}

    public record Line(UUID id, ChargeDtos.ChargeKind kind, Integer bedDay, UUID bedClassId, UUID stockItemId, long qtyUnits, long amountPaise, Instant chargedAt) {}

    public record Part(Line line, long coveredPaise, long outsidePaise, long absorbedPaise) {}

    public record Result(List<Part> parts, long coveredPaise, long outsidePaise, long absorbedPaise) {
        /** The bill so far with the package: its price and what is outside it, not absorbed. */
        public long totalPaise(long pricePaise) { return pricePaise + outsidePaise; }
    }

    public static Result split(Terms t, List<Line> lines, Set<UUID> absorbed) {
        List<Line> order = new ArrayList<>(lines);
        order.sort(Comparator.comparing(Line::chargedAt).thenComparing(Line::id));
        Map<UUID, Long> itemsLeft = new HashMap<>(t.items());
        long allowanceLeft = t.allowancePaise();
        List<Part> parts = new ArrayList<>();
        long covered = 0, outside = 0, absorbedSum = 0;
        for (Line l : order) {
            long cov;
            if (l.kind() == ChargeDtos.ChargeKind.BED) {
                boolean inDays = l.bedDay() != null && l.bedDay() <= t.bedDays();
                boolean inClass = t.bedClassIds().isEmpty() || t.bedClassIds().contains(l.bedClassId());
                cov = inDays && inClass ? l.amountPaise() : 0;
            } else {
                long units = Math.max(0, l.qtyUnits());
                long inc = Math.min(units, itemsLeft.getOrDefault(l.stockItemId(), 0L));
                if (inc > 0) itemsLeft.merge(l.stockItemId(), -inc, Long::sum);
                long byItems = units == 0 ? 0 : Math.floorDiv(l.amountPaise() * inc, units);
                long rest = l.amountPaise() - byItems;
                long byAllowance = Math.max(0, Math.min(rest, allowanceLeft));
                allowanceLeft -= byAllowance;
                cov = byItems + byAllowance;
            }
            long out = l.amountPaise() - cov;
            long abs = 0;
            if (out > 0 && absorbed.contains(l.id())) { abs = out; out = 0; }
            parts.add(new Part(l, cov, out, abs));
            covered += cov; outside += out; absorbedSum += abs;
        }
        return new Result(parts, covered, outside, absorbedSum);
    }
}
