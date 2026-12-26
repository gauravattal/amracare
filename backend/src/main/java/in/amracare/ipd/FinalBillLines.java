package in.amracare.ipd;

import in.amracare.billing.Bills.IpdLine;

import java.math.BigDecimal;
import java.util.*;

/**
 * DEV-060: the lines of a stay's final bill from its charges (pure). Without a package, bed days of one class at one
 * price are one line (qty the days) and a consumable's units at one price are one line. With a package, the package is
 * one line at its price and each charge's part outside it (not absorbed) is a line of its own.
 */
final class FinalBillLines {
    private FinalBillLines() {}

    /** A live charge (not reversed): for a bed day, {@code group} is the bed class's name; for a consumable, the item's. */
    record Charge(UUID id, ChargeDtos.ChargeKind kind, String group, UUID groupKey, long units, long amountPaise, BigDecimal gstRate, String hsn) {}

    record PackageTerms(String name, long pricePaise, BigDecimal gstRate, String sac) {}

    static List<IpdLine> without(List<Charge> charges) {
        record Key(ChargeDtos.ChargeKind kind, UUID groupKey, long unit, BigDecimal rate, String hsn) {}
        Map<Key, long[]> qty = new LinkedHashMap<>();
        Map<Key, String> names = new HashMap<>();
        List<IpdLine> odd = new ArrayList<>();
        for (Charge c : charges) {
            if (c.units() <= 0) continue;
            if (c.amountPaise() % c.units() != 0) {   // a price that does not divide by the units: a line of its own
                odd.add(new IpdLine(c.group() + " (" + c.units() + " units)", c.hsn(), 1, c.amountPaise(), c.gstRate()));
                continue;
            }
            Key k = new Key(c.kind(), c.groupKey(), c.amountPaise() / c.units(), c.gstRate().stripTrailingZeros(), c.hsn());
            qty.computeIfAbsent(k, x -> new long[1])[0] += c.units();
            names.putIfAbsent(k, c.group());
        }
        List<IpdLine> out = new ArrayList<>();
        qty.forEach((k, q) -> out.add(new IpdLine(k.kind() == ChargeDtos.ChargeKind.BED ? "Bed charges · " + names.get(k) + " (per day)" : names.get(k),
            k.hsn(), Math.toIntExact(q[0]), k.unit(), k.rate())));
        out.sort(Comparator.comparing((IpdLine l) -> l.description().startsWith("Bed charges") ? 0 : 1));
        out.addAll(odd);
        return out;
    }

    /** The package line, then each charge's outside part: {@code outside} maps a charge to its outside paise. */
    static List<IpdLine> with(PackageTerms p, List<Charge> charges, Map<UUID, Long> outside) {
        List<IpdLine> out = new ArrayList<>();
        out.add(new IpdLine("Package · " + p.name(), p.sac(), 1, p.pricePaise(), p.gstRate()));
        for (Charge c : charges) {
            Long part = outside.get(c.id());
            if (part == null || part <= 0) continue;
            String what = c.kind() == ChargeDtos.ChargeKind.BED ? "Bed day outside the package · " + c.group() : "Outside the package · " + c.group();
            out.add(new IpdLine(what, c.hsn(), 1, part, c.gstRate()));
        }
        return out;
    }
}
