package in.amracare.notification;

import in.amracare.shared.Lang;
import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.assertj.core.api.Assertions.*;

/** DEV-011 done-when: a template renders in 3 languages. */
class TemplateCatalogTest {
    final TemplateCatalog catalog = new TemplateCatalog();

    @Test void tokenMessageRendersInEnglishMarathiAndHindi() {
        Template t = catalog.find("opd.token_issued").orElseThrow();
        var p = Map.of("hospital", "Sai Clinic", "token", "11", "doctor", "Dr. Deshmukh");
        assertThat(t.render(Lang.EN, p)).isEqualTo("Sai Clinic: your token is 11 for Dr. Deshmukh. We will message you when your turn is near.");
        assertThat(t.render(Lang.MR, p)).isEqualTo("Sai Clinic: Dr. Deshmukh यांच्यासाठी तुमचा टोकन क्रमांक 11 आहे. तुमचा नंबर जवळ आल्यावर आम्ही संदेश पाठवू.");
        assertThat(t.render(Lang.HI, p)).isEqualTo("Sai Clinic: Dr. Deshmukh के लिए आपका टोकन नंबर 11 है। आपकी बारी नज़दीक आने पर हम संदेश भेजेंगे।");
    }

    @Test void everyTemplateHasAllLanguagesInTheRightScript() {
        assertThat(catalog.all()).hasSizeGreaterThanOrEqualTo(6);
        for (Template t : catalog.all()) {
            for (Lang l : Lang.values()) assertThat(t.text()).containsKey(l);
            assertThat(t.text().get(Lang.MR)).as(t.code() + " mr").containsPattern("[\\u0900-\\u097F]");
            assertThat(t.text().get(Lang.HI)).as(t.code() + " hi").containsPattern("[\\u0900-\\u097F]");
            assertThat(t.whatsappName()).as(t.code()).matches("[a-z0-9_]{1,512}");
            assertThat(t.smsDltTemplateId()).as(t.code()).isNotBlank();
        }
    }

    @Test void marketingTellsPeopleHowToStop() {
        for (Template t : catalog.all())
            if (t.category() == Category.MARKETING)
                for (Lang l : Lang.values()) assertThat(t.text().get(l)).as(t.code() + " " + l).contains("STOP");
    }

    @Test void missingExtraOrBadParametersAreRefused() {
        Template t = catalog.find("otp.login").orElseThrow();
        assertThatThrownBy(() -> t.render(Lang.EN, Map.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> t.render(Lang.EN, Map.of("code", "1234", "extra", "x"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> t.render(Lang.EN, Map.of("code", "12\n34"))).isInstanceOf(IllegalArgumentException.class);
        assertThat(t.render(Lang.EN, Map.of("code", "$1\\2"))).startsWith("$1\\2 is your");   // no regex surprises
    }

    @Test void throttledQueueMessageIsLimitedToOnePerTenMinutes() {
        Template t = catalog.find("opd.turn_near").orElseThrow();
        assertThat(t.throttleGroup()).isEqualTo("opd-queue");
        assertThat(t.throttleMinutes()).isEqualTo(10);
    }
}
