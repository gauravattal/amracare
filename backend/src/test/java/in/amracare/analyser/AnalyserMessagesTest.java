package in.amracare.analyser;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/** DEV-096: results read from a Mindray BC-5150 HL7 ORU^R01 and an Erba XL-640 ASTM message, as those analysers send them. */
class AnalyserMessagesTest {
    static String sample(String name, String sample) throws Exception {
        return new ClassPathResource("analyser/" + name).getContentAsString(StandardCharsets.ISO_8859_1).replace("%SAMPLE%", sample);
    }

    @Test void mindrayHl7() throws Exception {
        var p = AnalyserMessages.hl7(sample("mindray-bc5150-oru.hl7", "A1B2C3D4E5"));
        assertThat(p.controlId()).isEqualTo("1001");
        assertThat(p.specimens()).hasSize(1);
        var s = p.specimens().getFirst();
        assertThat(s.sampleId()).isEqualTo("A1B2C3D4E5");
        assertThat(s.results()).extracting(AnalyserMessages.Result::code).containsExactly("WBC", "HGB", "PLT");   // the take mode (IS) and the histogram (ED) are left out
        assertThat(s.results().get(1)).isEqualTo(new AnalyserMessages.Result("HGB", "HGB", "10.2", "g/dL", "12.0-16.0", "L"));
        assertThat(AnalyserMessages.summary(s.results())).isEqualTo("WBC 7.12 10*3/uL; HGB 10.2 g/dL (L); PLT 85 10*3/uL (L)");
        assertThat(AnalyserMessages.hl7Ack("1001", true, null)).contains("ACK^R01").endsWith("MSA|AA|1001\r");
    }

    @Test void mllpFramingAndNewlinesAreTolerated() throws Exception {
        String framed = "\u000b" + sample("mindray-bc5150-oru.hl7", "A1B2C3D4E5").replace("\r", "\r\n") + "\u001c\r";
        assertThat(AnalyserMessages.hl7(framed).specimens().getFirst().results()).hasSize(3);
    }

    @Test void erbaAstm() throws Exception {
        var p = AnalyserMessages.astm(sample("erba-xl640.astm", "B2C3D4E5F6"));
        assertThat(p.controlId()).isEqualTo("20261227101500");
        var s = p.specimens().getFirst();
        assertThat(s.sampleId()).isEqualTo("B2C3D4E5F6");
        assertThat(s.results()).containsExactly(new AnalyserMessages.Result("GLU", "GLU", "142", "mg/dL", "70-110", "H"),
            new AnalyserMessages.Result("CREA", "CREA", "0.9", "mg/dL", "0.6-1.2", ""));
    }

    @Test void astmFramesLeftByABridgeAreTolerated() {
        String frames = "\u00021H|\\^&|||XL-640\r\u00032A\r\u00022O|1|C3D4E5F6A7\r\u00033B\r\u00023R|1|^^^UREA|28|mg/dL|15^40|N\r\u000344\r";
        var p = AnalyserMessages.astm(frames);
        assertThat(p.specimens().getFirst().sampleId()).isEqualTo("C3D4E5F6A7");
        assertThat(p.specimens().getFirst().results().getFirst().value()).isEqualTo("28");
    }

    @Test void flags() {
        assertThat(AnalyserMessages.flag("HH")).isEqualTo("H");
        assertThat(AnalyserMessages.flag("<")).isEqualTo("L");
        assertThat(AnalyserMessages.flag("N")).isEmpty();
        assertThat(AnalyserMessages.flag(null)).isEmpty();
    }
}
