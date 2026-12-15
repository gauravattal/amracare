package in.amracare.identity;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class TokenClaimsTest {
    static final String T = "0193b7a0-0000-7000-8000-00000000000a", F = "0193b7a0-0000-7000-8000-0000000000f1";

    static Map<String, Object> claims(Object tenant, Object facilities, Object roles) {
        var m = new HashMap<String, Object>();
        m.put("sub", "kc-user-1");
        if (tenant != null) m.put("tenant_id", tenant);
        if (facilities != null) m.put("facility_ids", facilities);
        if (roles != null) m.put("realm_access", Map.of("roles", roles));
        return m;
    }

    @Test void readsAValidToken() {
        var u = TokenClaims.toUser(claims(T, List.of(F), List.of("doctor", "offline_access", "default-roles-amracare")));
        assertThat(u.tenantId()).hasToString(T);
        assertThat(u.facilityIds()).containsExactly(UUID.fromString(F));
        assertThat(u.roles()).containsExactly(Role.DOCTOR);   // Keycloak's own roles are ignored
    }

    @Test void readsHyphenatedRoleNames() {
        assertThat(TokenClaims.toUser(claims(T, List.of(F), List.of("platform-ops"))).roles()).containsExactly(Role.PLATFORM_OPS);
        assertThatThrownBy(() -> TokenClaims.toUser(claims(T, List.of(F), List.of("PLATFORM_OPS")))).isInstanceOf(TokenClaims.InvalidToken.class);
    }

    @Test void refusesMissingOrBadTenant() {
        assertThatThrownBy(() -> TokenClaims.toUser(claims(null, List.of(F), List.of("doctor")))).isInstanceOf(TokenClaims.InvalidToken.class);
        assertThatThrownBy(() -> TokenClaims.toUser(claims("not-a-uuid", List.of(F), List.of("doctor")))).isInstanceOf(TokenClaims.InvalidToken.class);
    }

    @Test void refusesNoFacilityOrNoRole() {
        assertThatThrownBy(() -> TokenClaims.toUser(claims(T, List.of(), List.of("doctor")))).isInstanceOf(TokenClaims.InvalidToken.class);
        assertThatThrownBy(() -> TokenClaims.toUser(claims(T, List.of(F), List.of("superuser")))).isInstanceOf(TokenClaims.InvalidToken.class);
        assertThatThrownBy(() -> TokenClaims.toUser(claims(T, List.of(F), null))).isInstanceOf(TokenClaims.InvalidToken.class);
    }
}
