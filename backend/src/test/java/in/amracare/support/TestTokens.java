package in.amracare.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Replaces Keycloak in tests: the bearer token is "<user>.<role>", e.g. "rita.reception" (bearer tokens may not contain ":"), for Hospital A, branch A.
 * "<user>.patient" is a patient-app token instead (azp amracare-patient, role patient, phone +919800000002, no hospital);
 * a staff user whose name starts "two-" (e.g. "two-ajay.admin") works at both branches of hospital A (FACILITY_A, FACILITY_A2);
 * a user written "p" + ten digits (e.g. "p9800000077.patient") gets that number instead, for tests of records by phone.
 * Import it with @Import(TestTokens.class) in a @SpringBootTest.
 */
@TestConfiguration
public class TestTokens {
    @Bean
    JwtDecoder testJwtDecoder() {
        return token -> {
            String[] p = token.split("\\.");
            if (p.length != 2) throw new JwtException("test token must be user.role");
            String phone = p[0].matches("p\\d{10}") ? "+91" + p[0].substring(1) : "+919800000002";
            if (p[1].equals("patient")) return Jwt.withTokenValue(token).header("alg", "none")
                .subject(p[0])
                .claims(c -> c.putAll(Map.of("azp", "amracare-patient", "phone_number", phone, "name", "Sunita Patil",
                    "realm_access", Map.of("roles", List.of("patient")))))
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(600))
                .build();
            // DEV-020: "name.role~<tenant>~<branch>[~<branch>…]" is a user of another hospital (one made by signup in a test)
            String[] r = p[1].split("~");
            String tenant = r.length > 1 ? r[1] : TestData.TENANT_A.toString();
            List<String> branches = r.length > 2 ? List.of(r).subList(2, r.length)
                : p[0].startsWith("two-") ? List.of(TestData.FACILITY_A.toString(), TestData.FACILITY_A2.toString())
                : List.of(TestData.FACILITY_A.toString());
            return Jwt.withTokenValue(token).header("alg", "none")
                .subject(p[0])
                .claims(c -> c.putAll(Map.of(
                    "azp", "amracare-web",
                    "name", "Test " + p[0],
                    "tenant_id", tenant,
                    "facility_ids", branches,
                    "realm_access", Map.of("roles", List.of(r[0])))))
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(600))
                .build();
        };
    }
}
