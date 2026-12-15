package in.amracare.numbering;

import in.amracare.shared.IstClock;

import java.time.LocalDate;
import java.util.regex.Pattern;

/**
 * A document number such as AMR1/2627/000042: prefix, compact financial year, six-digit sequence.
 * Always 16 characters or fewer, using only A-Z, 0-9 and '/', so it is a valid GST invoice number (rule 46).
 */
public record DocumentNumber(String prefix, String financialYear, long sequence) {
    static final Pattern PREFIX = Pattern.compile("[A-Z0-9]{1,4}");
    static final long MAX = 999_999;

    public DocumentNumber {
        if (prefix == null || !PREFIX.matcher(prefix).matches()) throw new IllegalArgumentException("prefix must be 1-4 of A-Z, 0-9: " + prefix);
        if (financialYear == null || !financialYear.matches("\\d{4}-\\d{2}")) throw new IllegalArgumentException("financial year like 2026-27: " + financialYear);
        if (sequence < 1 || sequence > MAX) throw new IllegalArgumentException("sequence out of range: " + sequence);
    }

    public static DocumentNumber of(String prefix, LocalDate documentDate, long sequence) {
        return new DocumentNumber(prefix, IstClock.financialYear(documentDate), sequence);
    }

    /** "2026-27" becomes "2627". */
    static String compactYear(String financialYear) {
        return financialYear.substring(2, 4) + financialYear.substring(5, 7);
    }

    /** The printed form, e.g. "AMR1/2627/000042". */
    @Override public String toString() {
        return prefix + "/" + compactYear(financialYear) + "/" + String.format("%06d", sequence);
    }
}
