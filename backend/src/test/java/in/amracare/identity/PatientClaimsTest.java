package in.amracare.identity;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class PatientClaimsTest {
    static Map<String, Object> claims(String azp, Object roles, Object phone) {
        var m = new HashMap<String, Object>();
        m.put("sub", "kc-patient-1");
        if (azp != null) m.put("azp", azp);
        if (roles != null) m.put("realm_access", Map.of("roles", roles));
        if (phone != null) m.put("phone_number", phone);
        return m;
    }

    @Test void readsAPatientToken() {
        var c = claims("amracare-patient", List.of("patient", "offline_access"), "98000 00002");
        c.put("name", "  Sunita Patil ");
        assertThat(PatientClaims.toPatient(c)).isEqualTo(new PatientUser("kc-patient-1", "+919800000002", "Sunita Patil"));
    }

    @Test void nameIsOptional() {
        assertThat(PatientClaims.toPatient(claims("amracare-patient", List.of("patient"), "+919800000002")).name()).isNull();
    }

    @Test void refusesStaffTokensWrongRoleOrBadPhone() {
        for (var c : List.of(
                claims("amracare-web", List.of("patient"), "+919800000002"),     // staff app
                claims(null, List.of("patient"), "+919800000002"),               // no azp
                claims("amracare-patient", List.of("doctor"), "+919800000002"),  // no patient role
                claims("amracare-patient", null, "+919800000002"),
                claims("amracare-patient", List.of("patient"), null),            // no phone
                claims("amracare-patient", List.of("patient"), "12345")))        // not a mobile number
            assertThatThrownBy(() -> PatientClaims.toPatient(c)).isInstanceOf(TokenClaims.InvalidToken.class);
    }

    @Test void staffSideRefusesPatientAppTokens() {
        var c = TokenClaimsTest.claims(TokenClaimsTest.T, List.of(TokenClaimsTest.F), List.of("doctor"));
        c.put("azp", "amracare-patient");
        assertThatThrownBy(() -> TokenClaims.toUser(c)).isInstanceOf(TokenClaims.InvalidToken.class).hasMessageContaining("patient-app");
    }
}
