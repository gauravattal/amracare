package in.amracare.shared;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Arrays;

/**
 * Indian rupees held as whole paise in a long, so sums never drift.
 * Percentages (GST) round half-up to the paisa, as on a printed GST invoice.
 */
public record Money(long paise) implements Comparable<Money> {

    public static final Money ZERO = new Money(0);

    public static Money ofRupees(long rupees) { return new Money(Math.multiplyExact(rupees, 100)); }

    /** Parses "342", "342.5" or "342.50"; more than two decimals is refused rather than rounded. */
    public static Money parse(String rupees) {
        BigDecimal v = new BigDecimal(rupees.trim());
        if (v.scale() > 2 && v.stripTrailingZeros().scale() > 2)
            throw new IllegalArgumentException("more than two decimals: " + rupees);
        return new Money(v.movePointRight(2).longValueExact());
    }

    public Money plus(Money o) { return new Money(Math.addExact(paise, o.paise)); }
    public Money minus(Money o) { return new Money(Math.subtractExact(paise, o.paise)); }
    public Money times(long qty) { return new Money(Math.multiplyExact(paise, qty)); }
    public boolean isNegative() { return paise < 0; }

    /** e.g. percent("18") for 18% GST, percent("2.5") for half of 5%. */
    public Money percent(String rate) {
        BigDecimal r = BigDecimal.valueOf(paise).multiply(new BigDecimal(rate))
                .divide(BigDecimal.valueOf(100), 0, RoundingMode.HALF_UP);
        return new Money(r.longValueExact());
    }

    /** Splits into parts whose sum is exactly this amount; the first parts take the leftover paise. */
    public Money[] split(int parts) {
        if (parts <= 0) throw new IllegalArgumentException("parts must be positive");
        long base = Math.floorDiv(paise, parts), rest = Math.floorMod(paise, parts);
        Money[] out = new Money[parts];
        Arrays.setAll(out, i -> new Money(base + (i < rest ? 1 : 0)));
        return out;
    }

    @Override public int compareTo(Money o) { return Long.compare(paise, o.paise); }

    /** "₹1,12,770.00" with Indian digit grouping. */
    @Override public String toString() {
        long abs = Math.abs(paise), rupees = abs / 100;
        String s = Long.toString(rupees);
        StringBuilder g = new StringBuilder();
        if (s.length() > 3) {
            String head = s.substring(0, s.length() - 3);
            for (int i = 0; i < head.length(); i++) {
                if (i > 0 && (head.length() - i) % 2 == 0) g.append(',');
                g.append(head.charAt(i));
            }
            g.append(',').append(s.substring(s.length() - 3));
        } else g.append(s);
        return (paise < 0 ? "-" : "") + "₹" + g + "." + String.format("%02d", abs % 100);
    }
}
