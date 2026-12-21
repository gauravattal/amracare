package in.amracare.staff;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

/** Chooses where staff logins live: Keycloak when amracare.keycloak.admin.url is set, otherwise in memory. */
@Configuration
@EnableConfigurationProperties(StaffProperties.class)
class StaffConfig {
    private static final Logger log = LoggerFactory.getLogger(StaffConfig.class);

    @Bean
    StaffDirectory staffDirectory(StaffProperties props, RestClient.Builder http) {
        var kc = props.admin();
        if (kc == null || kc.url() == null || kc.url().isBlank()) {
            log.warn("staff logins: no amracare.keycloak.admin.url, keeping them in memory (tests and local runs only)");
            return new FakeStaffDirectory();
        }
        if (kc.clientSecret() == null || kc.clientSecret().isBlank())
            throw new IllegalStateException("amracare.keycloak.admin.client-secret must be set with amracare.keycloak.admin.url");
        return new KeycloakStaffDirectory(http, kc);
    }
}
