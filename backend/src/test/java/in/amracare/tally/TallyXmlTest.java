package in.amracare.tally;

import in.amracare.tally.TallyXml.Entry;
import in.amracare.tally.TallyXml.Ledger;
import in.amracare.tally.TallyXml.Voucher;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** DEV-082: the Tally XML is well formed, debits and credits are signed as Tally writes them, and GST is split by hand. */
class TallyXmlTest {
    static org.w3c.dom.Document parse(String xml) throws Exception {
        return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
    }

    @Test void aSaleIsWrittenWithTallysSigns() throws Exception {
        var v = new Voucher("v1", "Sales", LocalDate.of(2029, 1, 15), "B/26-27/0001", null, "AmraCare bill B/26-27/0001", "Patients",
            List.of(new Entry("Patients", 37000), new Entry("Consultation fees", -30000), new Entry("Other hospital charges", -5932),
                new Entry("Output CGST 9%", -534), new Entry("Output SGST 9%", -534)));
        assertThat(v.sum()).isZero();
        var doc = parse(TallyXml.vouchers("Shree Sai Hospital & Clinic", List.of(v)));
        assertThat(doc.getElementsByTagName("SVCURRENTCOMPANY").item(0).getTextContent()).isEqualTo("Shree Sai Hospital & Clinic");
        assertThat(doc.getElementsByTagName("REPORTNAME").item(0).getTextContent()).isEqualTo("Vouchers");
        var voucher = (Element) doc.getElementsByTagName("VOUCHER").item(0);
        assertThat(voucher.getAttribute("VCHTYPE")).isEqualTo("Sales");
        assertThat(voucher.getAttribute("REMOTEID")).isEqualTo("amracare-v1");
        assertThat(doc.getElementsByTagName("DATE").item(0).getTextContent()).isEqualTo("20290115");
        var entries = doc.getElementsByTagName("ALLLEDGERENTRIES.LIST");
        assertThat(entries.getLength()).isEqualTo(5);
        var first = (Element) entries.item(0);
        assertThat(first.getElementsByTagName("ISDEEMEDPOSITIVE").item(0).getTextContent()).isEqualTo("Yes");   // debit
        assertThat(first.getElementsByTagName("AMOUNT").item(0).getTextContent()).isEqualTo("-370.00");
        var fee = (Element) entries.item(1);
        assertThat(fee.getElementsByTagName("ISDEEMEDPOSITIVE").item(0).getTextContent()).isEqualTo("No");     // credit
        assertThat(fee.getElementsByTagName("AMOUNT").item(0).getTextContent()).isEqualTo("300.00");
    }

    @Test void mastersCarryGroupsGstHeadsAndGstin() throws Exception {
        var doc = parse(TallyXml.masters(null, List.of(Ledger.of("Patients", "Sundry Debtors"), new Ledger("Output CGST 2.5%", "Duties & Taxes", "Central Tax", new BigDecimal("2.50"), null),
            new Ledger("Vidarbha Pharma <Wholesale>", "Sundry Creditors", null, null, "27ABCDE1234F1Z5"))));
        assertThat(doc.getElementsByTagName("STATICVARIABLES").getLength()).isZero();   // no company: the one open in Tally
        assertThat(doc.getElementsByTagName("LEDGER").getLength()).isEqualTo(3);
        var gst = (Element) doc.getElementsByTagName("LEDGER").item(1);
        assertThat(gst.getElementsByTagName("PARENT").item(0).getTextContent()).isEqualTo("Duties & Taxes");
        assertThat(gst.getElementsByTagName("GSTDUTYHEAD").item(0).getTextContent()).isEqualTo("Central Tax");
        assertThat(gst.getElementsByTagName("RATEOFTAXCALCULATION").item(0).getTextContent()).isEqualTo("2.5");
        var sup = (Element) doc.getElementsByTagName("LEDGER").item(2);
        assertThat(sup.getAttribute("NAME")).isEqualTo("Vidarbha Pharma <Wholesale>");
        assertThat(sup.getElementsByTagName("PARTYGSTIN").item(0).getTextContent()).isEqualTo("27ABCDE1234F1Z5");
    }

    @Test void gstIncludedIsSplitByHand() {
        // ₹1,120 with 12% GST: taxable 1000, tax 120 = 60 + 60
        assertThat(TallyXml.split(112000, new BigDecimal("12"))).containsExactly(100000, 6000, 6000);
        // ₹99.99 at 5%: 9999 × 100 / 105 = 9522.857 → 9523; tax 476 = 238 + 238
        assertThat(TallyXml.split(9999, new BigDecimal("5.00"))).containsExactly(9523, 238, 238);
        // an odd paisa of tax goes to SGST
        assertThat(TallyXml.split(1001, new BigDecimal("18"))).containsExactly(848, 76, 77);
        assertThat(TallyXml.split(5000, BigDecimal.ZERO)).containsExactly(5000, 0, 0);
        assertThat(TallyXml.pct(new BigDecimal("6.00"))).isEqualTo("6%");
        assertThat(TallyXml.pct(new BigDecimal("1.25"))).isEqualTo("1.25%");
    }

    @Test void checkFindsWhatWouldStopAnImport() {
        var ledgers = List.of(Ledger.of("Patients", "Sundry Debtors"), Ledger.of("Cash", "Cash-in-Hand"));
        var good = new Voucher("a", "Receipt", LocalDate.of(2029, 1, 1), "R/1", null, "n", "Patients", List.of(new Entry("Cash", 500), new Entry("Patients", -500)));
        var off = new Voucher("b", "Receipt", LocalDate.of(2029, 1, 1), "R/2", null, "n", "Patients", List.of(new Entry("Cash", 500), new Entry("Patients", -499)));
        var unknown = new Voucher("c", "Receipt", LocalDate.of(2029, 1, 1), "R/3", null, "n", "Patients", List.of(new Entry("Bank", 500), new Entry("Patients", -500)));
        assertThat(TallyXml.check(ledgers, List.of(good))).isEmpty();
        assertThat(TallyXml.check(ledgers, List.of(off, unknown)))
            .containsExactly("Receipt R/2 does not balance by 0.01", "Receipt R/3 uses ledger Bank that is not in the masters");
    }

    @Test void controlCharactersAreDroppedAndMarkupEscaped() {
        assertThat(TallyXml.esc("A & B <c> \"d\" 'e'\u0007")).isEqualTo("A &amp; B &lt;c&gt; &quot;d&quot; &apos;e&apos;");
        assertThat(TallyXml.esc("डॉ. पाटील")).isEqualTo("डॉ. पाटील");
    }
}
