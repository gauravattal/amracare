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
 * "<user>.patient" is a patient-app token instead (azp amracare-patient, role patient, phone +919800000002, no hospital).
 * Import it with @Import(TestTokens.class) in a @SpringBootTest.
 */
@TestConfiguration
public class TestTokens {
    @Bean
    JwtDecoder testJwtDecoder() {
        return token -> {
            String[] p = token.split("\\.");
            if (p.length != 2) throw new JwtException("test token must be user.role");
            if (p[1].equals("patient")) return Jwt.withTokenValue(token).header("alg", "none")
                .subject(p[0])
                .claims(c -> c.putAll(Map.of("azp", "amracare-patient", "phone_number", "+919800000002", "name", "Sunita Patil",
                    "realm_access", Map.of("roles", List.of("patient")))))
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(600))
                .build();
            return Jwt.withTokenValue(token).header("alg", "none")
                .subject(p[0])
                .claims(c -> c.putAll(Map.of(
                    "azp", "amracare-web",
                    "tenant_id", TestData.TENANT_A.toString(),
                    "facility_ids", List.of(TestData.FACILITY_A.toString()),
                    "realm_access", Map.of("roles", List.of(p[1])))))
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(600))
                .build();
        };
    }
}
