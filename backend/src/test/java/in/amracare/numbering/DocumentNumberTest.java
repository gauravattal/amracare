package in.amracare.numbering;

import org.junit.jupiter.api.Test;
import java.time.LocalDate;
import static org.assertj.core.api.Assertions.*;

class DocumentNumberTest {
    @Test void printsPrefixCompactYearAndSixDigits() {
        assertThat(DocumentNumber.of("AMR1", LocalDate.of(2026, 12, 15), 42)).hasToString("AMR1/2627/000042");
        assertThat(DocumentNumber.of("B", LocalDate.of(2027, 3, 31), 1)).hasToString("B/2627/000001");
        assertThat(DocumentNumber.of("B", LocalDate.of(2027, 4, 1), 1)).hasToString("B/2728/000001");
        assertThat(DocumentNumber.of("X", LocalDate.of(2099, 6, 1), 1)).hasToString("X/9900/000001");
    }

    @Test void longestNumberIsAValidGstInvoiceNumber() {
        String s = DocumentNumber.of("ZZZ9", LocalDate.of(2026, 12, 15), 999_999).toString();
        assertThat(s).hasSize(16).matches("[A-Za-z0-9/-]{1,16}");
    }

    @Test void refusesBadParts() {
        assertThatThrownBy(() -> DocumentNumber.of("amr", LocalDate.now(), 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DocumentNumber.of("AMR12", LocalDate.now(), 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DocumentNumber.of("AMR1", LocalDate.now(), 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DocumentNumber.of("AMR1", LocalDate.now(), 1_000_000)).isInstanceOf(IllegalArgumentException.class);
    }
}
