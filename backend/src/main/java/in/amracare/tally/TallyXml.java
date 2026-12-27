package in.amracare.tally;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * DEV-082: Tally's XML import format (an ENVELOPE with an Import Data request). Masters: ledgers with their group.
 * Vouchers: each with its ledger entries; a debit is written ISDEEMEDPOSITIVE Yes with a negative AMOUNT, a credit
 * ISDEEMEDPOSITIVE No with a positive one, as Tally exports them. Pure; {@link #check} is what an import needs.
 */
final class TallyXml {
    private TallyXml() {}
    static final DateTimeFormatter DAY = DateTimeFormatter.BASIC_ISO_DATE;   // 20290115

    /** A ledger: its name, Tally group, and for GST ledgers the duty head and rate; for parties the GSTIN. */
    record Ledger(String name, String parent, String dutyHead, BigDecimal rate, String gstin) {
        static Ledger of(String name, String parent) { return new Ledger(name, parent, null, null, null); }
    }
    /** paise &gt; 0 is a debit, &lt; 0 a credit. */
    record Entry(String ledger, long paise) {}
    record Voucher(String id, String type, LocalDate date, String number, String reference, String narration, String party, List<Entry> entries) {
        long debit() { return entries.stream().mapToLong(Entry::paise).filter(p -> p > 0).sum(); }
        long sum() { return entries.stream().mapToLong(Entry::paise).sum(); }
    }

    /** Problems that would stop an import: unbalanced vouchers, a ledger not in the masters, empty names. */
    static List<String> check(Collection<Ledger> ledgers, List<Voucher> vouchers) {
        Set<String> names = new HashSet<>();
        List<String> out = new ArrayList<>();
        for (var l : ledgers) {
            if (l.name() == null || l.name().isBlank()) out.add("a ledger without a name");
            else if (!names.add(l.name().toLowerCase(Locale.ROOT))) out.add("ledger " + l.name() + " twice");
        }
        for (var v : vouchers) {
            if (v.sum() != 0) out.add(v.type() + " " + v.number() + " does not balance by " + rupees(v.sum()));
            if (v.entries().size() < 2) out.add(v.type() + " " + v.number() + " has fewer than two entries");
            for (var e : v.entries())
                if (!names.contains(e.ledger().toLowerCase(Locale.ROOT))) out.add(v.type() + " " + v.number() + " uses ledger " + e.ledger() + " that is not in the masters");
        }
        return out;
    }

    static String masters(String company, Collection<Ledger> ledgers) {
        var b = open(company, "All Masters");
        for (var l : ledgers) {
            b.append("<TALLYMESSAGE xmlns:UDF=\"TallyUDF\"><LEDGER NAME=\"").append(esc(l.name())).append("\" ACTION=\"Create\">")
                .append("<NAME.LIST><NAME>").append(esc(l.name())).append("</NAME></NAME.LIST>")
                .append("<PARENT>").append(esc(l.parent())).append("</PARENT>");
            if (l.dutyHead() != null)
                b.append("<TAXTYPE>GST</TAXTYPE><GSTDUTYHEAD>").append(l.dutyHead()).append("</GSTDUTYHEAD><RATEOFTAXCALCULATION>")
                    .append(l.rate().stripTrailingZeros().toPlainString()).append("</RATEOFTAXCALCULATION>");
            if (l.gstin() != null) b.append("<GSTREGISTRATIONTYPE>Regular</GSTREGISTRATIONTYPE><PARTYGSTIN>").append(esc(l.gstin())).append("</PARTYGSTIN>");
            b.append("<ISBILLWISEON>No</ISBILLWISEON><AFFECTSSTOCK>No</AFFECTSSTOCK></LEDGER></TALLYMESSAGE>\n");
        }
        return close(b);
    }

    static String vouchers(String company, List<Voucher> vouchers) {
        var b = open(company, "Vouchers");
        for (var v : vouchers) {
            b.append("<TALLYMESSAGE xmlns:UDF=\"TallyUDF\"><VOUCHER REMOTEID=\"amracare-").append(v.id()).append("\" VCHTYPE=\"").append(esc(v.type()))
                .append("\" ACTION=\"Create\" OBJVIEW=\"Accounting Voucher View\">")
                .append("<DATE>").append(v.date().format(DAY)).append("</DATE>")
                .append("<VOUCHERTYPENAME>").append(esc(v.type())).append("</VOUCHERTYPENAME>")
                .append("<VOUCHERNUMBER>").append(esc(v.number())).append("</VOUCHERNUMBER>");
            if (v.reference() != null) b.append("<REFERENCE>").append(esc(v.reference())).append("</REFERENCE>");
            if (v.party() != null) b.append("<PARTYLEDGERNAME>").append(esc(v.party())).append("</PARTYLEDGERNAME>");
            b.append("<NARRATION>").append(esc(v.narration())).append("</NARRATION><PERSISTEDVIEW>Accounting Voucher View</PERSISTEDVIEW>");
            for (var e : v.entries()) {
                boolean debit = e.paise() > 0;
                b.append("<ALLLEDGERENTRIES.LIST><LEDGERNAME>").append(esc(e.ledger())).append("</LEDGERNAME><ISDEEMEDPOSITIVE>")
                    .append(debit ? "Yes" : "No").append("</ISDEEMEDPOSITIVE><AMOUNT>").append(rupees(-e.paise())).append("</AMOUNT></ALLLEDGERENTRIES.LIST>");
            }
            b.append("</VOUCHER></TALLYMESSAGE>\n");
        }
        return close(b);
    }

    private static StringBuilder open(String company, String report) {
        var b = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<ENVELOPE><HEADER><TALLYREQUEST>Import Data</TALLYREQUEST></HEADER><BODY><IMPORTDATA><REQUESTDESC><REPORTNAME>")
            .append(report).append("</REPORTNAME>");
        if (company != null && !company.isBlank()) b.append("<STATICVARIABLES><SVCURRENTCOMPANY>").append(esc(company)).append("</SVCURRENTCOMPANY></STATICVARIABLES>");
        return b.append("</REQUESTDESC><REQUESTDATA>\n");
    }
    private static String close(StringBuilder b) { return b.append("</REQUESTDATA></IMPORTDATA></BODY></ENVELOPE>\n").toString(); }

    static String rupees(long paise) {
        return BigDecimal.valueOf(paise, 2).toPlainString();
    }

    /** XML text and attribute escaping; control characters (not allowed in XML 1.0) are dropped. */
    static String esc(String s) {
        if (s == null) return "";
        var b = new StringBuilder(s.length());
        s.codePoints().forEach(c -> {
            switch (c) {
                case '&' -> b.append("&amp;");
                case '<' -> b.append("&lt;");
                case '>' -> b.append("&gt;");
                case '"' -> b.append("&quot;");
                case '\'' -> b.append("&apos;");
                default -> { if (c >= 0x20 || c == '\t') b.appendCodePoint(c); }
            }
        });
        return b.toString();
    }

    /** GST included in an amount: taxable = amount × 100 ÷ (100 + rate), rounded; the tax split in halves (CGST gets the odd paisa's floor). */
    static long[] split(long amount, BigDecimal rate) {
        if (rate.signum() == 0) return new long[] {amount, 0, 0};
        long taxable = BigDecimal.valueOf(amount).multiply(BigDecimal.valueOf(100)).divide(BigDecimal.valueOf(100).add(rate), 0, java.math.RoundingMode.HALF_UP).longValueExact();
        long tax = amount - taxable;
        long cgst = tax / 2;
        return new long[] {taxable, cgst, tax - cgst};
    }

    /** "12%", "2.5%" */
    static String pct(BigDecimal rate) { return rate.stripTrailingZeros().toPlainString() + "%"; }
}
