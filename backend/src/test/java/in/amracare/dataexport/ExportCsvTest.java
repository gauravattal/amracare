package in.amracare.dataexport;

import in.amracare.shared.Lang;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** DEV-049: the export file's cells are safe to open in a spreadsheet; the alert says what was exported. */
class ExportCsvTest {
    @Test void cellsASpreadsheetWouldRunAreDefused() {
        assertThat(Exports.cell("=HYPERLINK(\"http://x\")")).isEqualTo("'=HYPERLINK(\"http://x\")");
        assertThat(Exports.cell("+919822012345")).isEqualTo("'+919822012345");
        assertThat(Exports.cell("-2+3")).startsWith("'");
        assertThat(Exports.cell("@SUM(A1)")).startsWith("'");
        assertThat(Exports.cell("\tx")).startsWith("'");
        assertThat(Exports.cell("Sunita Patil")).isEqualTo("Sunita Patil");
        assertThat(Exports.cell("")).isEmpty();
    }

    @Test void everyCellIsQuotedAndQuotesDoubled() {
        var out = new StringBuilder();
        Exports.line(out, List.of("a", "say \"hi\"", "x,y", "मराठी"));
        assertThat(out.toString()).isEqualTo("\"a\",\"say \"\"hi\"\"\",\"x,y\",\"मराठी\"\r\n");
    }

    @Test void theAlertNamesWhatWasExported() {
        assertThat(Exports.what(Lang.EN, null, true)).isEqualTo("all branches, with mobile numbers");
        assertThat(Exports.what(Lang.MR, "Badnera clinic", false)).isEqualTo("Badnera clinic");
        assertThat(Exports.what(Lang.HI, null, true)).isEqualTo("सभी शाखाएँ, मोबाइल नंबर सहित");
        assertThat(Exports.newRef()).matches("[A-Z2-9]{8}");
    }
}
