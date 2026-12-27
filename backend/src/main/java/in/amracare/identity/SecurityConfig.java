package in.amracare.identity;

import jakarta.servlet.DispatcherType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Every API call needs a valid Keycloak access token (Bearer JWT). Open without a token: health probes (for Traefik and
 * the uptime monitor) and /api/webhooks/** (providers sign their calls instead). No sessions, no cookies, no CSRF
 * (the API is token-only).
 */
@Configuration
class SecurityConfig {
    @Bean
    SecurityFilterChain api(HttpSecurity http) throws Exception {
        return http
            .authorizeHttpRequests(a -> a
                // DEV-027: a server-sent event stream finishes on an async dispatch; the request was checked on the way in.
                .dispatcherTypeMatchers(DispatcherType.ASYNC).permitAll()
                .requestMatchers("/actuator/health", "/actuator/health/**", "/actuator/prometheus").permitAll()   // prod: only on port 8081, never routed by Traefik
                // Provider webhooks (WhatsApp, SMS) carry no user token; each controller checks the provider's signature or secret.
                .requestMatchers("/api/webhooks/**").permitAll()
                .requestMatchers(org.springframework.http.HttpMethod.POST, "/api/lab-bridge/messages").permitAll()   // DEV-096: the analyser's key is checked by Analysers
                .requestMatchers(org.springframework.http.HttpMethod.GET, "/api/display/*").permitAll()   // DEV-028: the secret link is the key
                .requestMatchers(org.springframework.http.HttpMethod.GET, "/api/rx/*").permitAll()        // DEV-032: a patient's prescription link; the code is the key
                // DEV-047: the patient pages; the link code is the key, a booking is confirmed by a code sent to the mobile
                .requestMatchers(org.springframework.http.HttpMethod.GET, "/api/t/*", "/api/book/*", "/api/f/*").permitAll()
                .requestMatchers(org.springframework.http.HttpMethod.POST, "/api/book/*/start", "/api/book/*/confirm").permitAll()
                .requestMatchers(org.springframework.http.HttpMethod.POST, "/api/signup/start", "/api/signup/*/finish").permitAll()   // DEV-020: a new clinic; the code to the mobile is the key
                .requestMatchers("/api/join/*").permitAll()   // DEV-021: a staff invitation link; the code is the key
                .requestMatchers(org.springframework.http.HttpMethod.GET, "/api/r/*").permitAll()   // DEV-024: the QR self-registration form
                .requestMatchers(org.springframework.http.HttpMethod.POST, "/api/r/*/start", "/api/r/*/confirm").permitAll()
                // Service-to-service calls (Keycloak → backend) with a shared secret; never routed from the internet.
                .requestMatchers("/internal/**").permitAll()
                .requestMatchers("/api/test/**").permitAll()   // DEV-017: exists only in the CI test environment; checks the internal secret itself
                // API description (switched off in production by springdoc.api-docs.enabled=false).
                .requestMatchers("/v3/api-docs/**").permitAll()
                .anyRequest().authenticated())
            .oauth2ResourceServer(o -> o.jwt(j -> {}))
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .csrf(c -> c.disable())
            .build();
    }
}
