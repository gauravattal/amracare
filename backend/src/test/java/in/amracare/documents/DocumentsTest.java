package in.amracare.documents;

import in.amracare.shared.Lang;
import org.junit.jupiter.api.Test;

import java.nio.file.*;
import java.util.List;

import static org.assertj.core.api.Assertions.*;

/** HTML side of the documents: labels complete in all languages, data printed and escaped. No Gotenberg needed. */
class DocumentsTest {
    final HtmlRenderer renderer = new HtmlRenderer();

    @Test void everyLanguageHasEveryLabel() {
        for (DocumentTemplate t : DocumentTemplate.values()) {
            var en = HtmlRenderer.labels(t, Lang.EN).keySet();
            for (Lang l : Lang.values()) {
                assertThat(HtmlRenderer.labels(t, l).keySet()).as(t + " " + l).isEqualTo(en);
                if (l != Lang.EN) assertThat(HtmlRenderer.labels(t, l).get("title")).containsPattern("[\\u0900-\\u097F]");
            }
            if (t != DocumentTemplate.PRESCRIPTION) continue;   // the rest are the prescription's own labels
            for (var timing : PrescriptionData.Timing.values()) assertThat(en).contains("timing." + timing);
            for (String k : List.of("freq.OD", "freq.WEEKLY", "unit.ML", "form.SYRUP", "timing.ANY", "issue.DOSE_ABOVE_MAX")) assertThat(en).contains(k);
        }
    }

    @Test void marathiPrescriptionPrintsEverything() throws Exception {
        String html = renderer.render(DocumentTemplate.PRESCRIPTION, 1, Lang.MR, SamplePrescription.marathi());
        assertThat(html).contains("lang=\"mr\"", "साई क्लिनिक, अमरावती", "डॉ. राहुल वानखडे", "MMC 2009/04/1234",
            "सुनीता पाटील", "46 वर्षे", "स्त्री", "15-12-2026", "AZITHROMYCIN", "1 - 0 - 0", "1 - 1 - 1", "जेवणानंतर", "उपाशीपोटी",
            "5 दिवस", "ॲलर्जी: Penicillin", "पुढील भेट", "20-12-2026", "RX1/2627/000042", "130/84", "62.5 kg", "100.4 °F");
        assertThat(html).doesNotContainPattern("[\\u0966-\\u096F]");   // numbers stay in 0-9 digits, as doctors and pharmacists write them
        // Kept for a visual check in a browser: build/preview/prescription-mr.html (fonts copied next to it).
        Path dir = Path.of("build/preview");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("prescription-mr.html"), html);
        for (String f : GotenbergClient.FONTS) Files.write(dir.resolve(f), GotenbergClient.font(f));
        for (Lang l : List.of(Lang.EN, Lang.HI))
            Files.writeString(dir.resolve("prescription-" + l.code() + ".html"), renderer.render(DocumentTemplate.PRESCRIPTION, 1, l, SamplePrescription.marathi()));
    }

    @Test void version2PrintsDoseFrequencyOverridesAndBothTimes() throws Exception {
        String html = renderer.render(DocumentTemplate.PRESCRIPTION, 2, Lang.MR, SamplePrescription.marathiV2());
        assertThat(html).contains("lang=\"mr\"", "साई क्लिनिक", "मुख्य रुग्णालय, राजापेठ, अमरावती", "MMC 2009/04/1234",
            "आरव पाटील", "3 वर्षे", "पुरुष", "15-12-2026 10:05", "16-12-2026 09:40", "आवृत्ती 2", "ताप कमी झाला नाही",
            "5 मिली", "दिवसातून दोनदा, जेवणानंतर", "फक्त गरज असल्यास", "झोपण्यापूर्वी", "थांबवायला सांगेपर्यंत", "7 दिवस",
            "तरीही दिले: या औषध गटाची ॲलर्जी. कारण: मागील वर्षी कोणताही त्रास झाला नाही", "14.5 kg", "102.0 °F", "SpO₂",
            "डॉ. राहुल वानखडे यांची इलेक्ट्रॉनिक सही", "RX-261215-3F9A2C", "ॲलर्जी: Penicillin", "5 दिवसांनी");
        assertThat(html).doesNotContain("कधीही").as("ANY timing is not printed");
        String en = renderer.render(DocumentTemplate.PRESCRIPTION, 2, Lang.EN, SamplePrescription.marathiV2());
        assertThat(en).contains("Seen", "Version 2: this replaces the earlier prescription", "Twice a day, After food",
            "Given despite: allergy to this group of medicines. Reason:", "Until told to stop", "3 yrs");
        String baby = renderer.render(DocumentTemplate.PRESCRIPTION, 2, Lang.HI, new RxSheet("R", 1, null, java.time.LocalDateTime.of(2026, 1, 1, 9, 0),
            java.time.LocalDateTime.of(2026, 1, 1, 9, 30), null, SamplePrescription.marathiV2().hospital(), SamplePrescription.marathiV2().doctor(),
            new RxSheet.Patient("<b>Baby</b>", 8, true, "F", "T-1"), null, null, null, null, null, null, SamplePrescription.marathiV2().items()));
        assertThat(baby).contains("8 महीने ~", "&lt;b&gt;Baby&lt;/b&gt;").doesNotContain("class=\"revised\"").doesNotContain("class=\"vitals\"");
        Path dir = Path.of("build/preview");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("prescription-v2-mr.html"), html);
        for (String f : GotenbergClient.FONTS) Files.write(dir.resolve(f), GotenbergClient.font(f));
    }

    @Test void patientTextIsEscaped() {
        var d = SamplePrescription.marathi();
        var evil = new PrescriptionData(d.prescriptionNo(), d.date(), null, d.hospital(), d.doctor(),
            new PrescriptionData.Patient("<script>alert(1)</script>", 30, "M", "A-1"), null, null, null, null, d.items(), null, null);
        String html = renderer.render(DocumentTemplate.PRESCRIPTION, 1, Lang.EN, evil);
        assertThat(html).doesNotContain("<script>alert(1)</script>").contains("&lt;script&gt;alert(1)&lt;/script&gt;");
        assertThat(html).doesNotContain("class=\"allergy\"").doesNotContain("class=\"vitals\"");   // empty parts left out
    }

    @Test void prescriptionNeedsAMedicine() {
        var d = SamplePrescription.marathi();
        assertThatThrownBy(() -> new PrescriptionData(d.prescriptionNo(), d.date(), null, d.hospital(), d.doctor(), d.patient(),
            null, null, null, null, List.of(), null, null)).isInstanceOf(IllegalArgumentException.class);
    }
}
