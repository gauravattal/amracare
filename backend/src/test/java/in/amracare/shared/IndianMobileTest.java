package in.amracare.shared;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class IndianMobileTest {
    @Test void acceptsWhatStaffType() {
        for (String typed : new String[]{"9822041112", "98220 41112", "098220-41112", "+91 98220 41112", "919822041112", "+919822041112"})
            assertThat(IndianMobile.parse(typed)).as(typed).map(IndianMobile::e164).hasValue("+919822041112");
    }
    @Test void refusesLandlinesAndJunk() {
        for (String typed : new String[]{"022 2662 2330", "5822041112", "98220", "+1 415 555 0100", "abc", "", null})
            assertThat(IndianMobile.parse(typed)).as(String.valueOf(typed)).isEmpty();
    }
    @Test void masksForLogs() {
        var m = IndianMobile.parse("9822041112").orElseThrow();
        assertThat(m.masked()).isEqualTo("+91 98xxxxx112");
        assertThat(m.toString()).doesNotContain("22041");
        assertThat(m.digits()).isEqualTo("919822041112");
    }
}
