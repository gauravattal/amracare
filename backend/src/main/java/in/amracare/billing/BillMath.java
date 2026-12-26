package in.amracare.billing;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

/**
 * DEV-040 the arithmetic of a bill (EC-44, EC-45; handbook 9w). Pure and exact: integers of paise throughout.
 * <ul>
 *   <li>A line's amount is quantity × unit price − discount. Prices include GST, so the line's taxable value is
 *       amount × 100 ÷ (100 + rate) rounded half-up to the paisa, and its GST is the rest, split into CGST (half,
 *       rounded half-up) and SGST (the remainder). So taxable + CGST + SGST is always exactly the amount.</li>
 *   <li>The bill's total is the sum of the line amounts; a single round-off (−50 to +50 paise, half-up to the rupee)
 *       makes the payable a whole number of rupees.</li>
 *   <li>The tax summary has one row per rate whose amounts add up to the total exactly.</li>
 * </ul>
 */
public final class BillMath {
    private BillMath() {}

    public record Line(long amount, long taxable, long cgst, long sgst, BigDecimal rate) {}
    public record RateRow(BigDecimal rate, long taxable, long cgst, long sgst, long amount) {}
    public record Totals(long total, long roundOff, long payable, List<RateRow> summary) {}

    public static long amount(int qty, long unitPrice, long discount) {
        if (qty < 1 || unitPrice < 0 || discount < 0) throw new IllegalArgumentException("bad line");
        long gross = Math.multiplyExact(unitPrice, qty);
        if (discount > gross) throw new IllegalArgumentException("discount above the line");
        return gross - discount;
    }

    public static Line line(long amount, BigDecimal rate) {
        if (amount < 0 || rate.signum() < 0) throw new IllegalArgumentException("bad line");
        BigDecimal r = rate.stripTrailingZeros();
        long taxable = BigDecimal.valueOf(amount).multiply(BigDecimal.valueOf(100))
            .divide(BigDecimal.valueOf(100).add(r), 0, RoundingMode.HALF_UP).longValueExact();
        long tax = amount - taxable;
        long cgst = (tax + 1) / 2;
        return new Line(amount, taxable, cgst, tax - cgst, r.scale() < 0 ? r.setScale(0) : r);
    }

    /** Rounded half-up to the rupee: 49 paise down, 50 up. */
    public static long roundOff(long total) {
        long rem = total % 100;
        return rem >= 50 ? 100 - rem : -rem;
    }

    public static Totals totals(List<Line> lines) {
        long total = 0;
        Map<BigDecimal, long[]> by = new TreeMap<>();
        for (Line l : lines) {
            total = Math.addExact(total, l.amount());
            long[] s = by.computeIfAbsent(l.rate().stripTrailingZeros(), k -> new long[4]);
            s[0] += l.taxable(); s[1] += l.cgst(); s[2] += l.sgst(); s[3] += l.amount();
        }
        List<RateRow> rows = new ArrayList<>();
        by.forEach((rate, s) -> rows.add(new RateRow(rate.scale() < 0 ? rate.setScale(0) : rate, s[0], s[1], s[2], s[3])));
        long ro = roundOff(total);
        return new Totals(total, ro, total + ro, rows);
    }

    /**
     * DEV-042: shares a credit note's amount over the bill's GST rates in proportion to each rate's amount (largest
     * remainder, so the parts add up exactly), then splits each part like a line. A credit note never exceeds the bill.
     */
    public static List<RateRow> creditSplit(List<RateRow> bill, long credit) {
        long total = bill.stream().mapToLong(RateRow::amount).sum();
        if (credit <= 0 || credit > total) throw new IllegalArgumentException("credit outside the bill");
        long[] part = new long[bill.size()];
        BigDecimal[] frac = new BigDecimal[bill.size()];
        long given = 0;
        for (int i = 0; i < bill.size(); i++) {
            BigDecimal exact = BigDecimal.valueOf(credit).multiply(BigDecimal.valueOf(bill.get(i).amount())).divide(BigDecimal.valueOf(total), 10, RoundingMode.DOWN);
            part[i] = exact.setScale(0, RoundingMode.DOWN).longValueExact();
            frac[i] = exact.subtract(BigDecimal.valueOf(part[i]));
            given += part[i];
        }
        Integer[] order = new Integer[bill.size()];
        for (int i = 0; i < order.length; i++) order[i] = i;
        java.util.Arrays.sort(order, (a, b) -> frac[b].compareTo(frac[a]) != 0 ? frac[b].compareTo(frac[a]) : Integer.compare(a, b));
        for (int k = 0; given < credit; k++, given++) part[order[k % order.length]]++;
        List<RateRow> out = new ArrayList<>();
        for (int i = 0; i < bill.size(); i++) {
            if (part[i] == 0) continue;
            Line l = line(part[i], bill.get(i).rate());
            out.add(new RateRow(l.rate(), l.taxable(), l.cgst(), l.sgst(), l.amount()));
        }
        return out;
    }

    /**
     * DEV-060: what the payer pays on a final bill: the payable less the patient-only lines, down to the rupee, and
     * never more than the approved amount. The patient pays the rest.
     */
    public static long payerShare(long payable, long patientOnly, long approved) {
        if (payable < 0 || patientOnly < 0 || approved < 0) throw new IllegalArgumentException("bad amounts");
        long eligible = Math.max(0, payable - patientOnly);
        eligible -= eligible % 100;
        return Math.min(eligible, approved - approved % 100);
    }
}
