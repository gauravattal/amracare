package in.amracare.staff;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * amracare.keycloak.admin.*: where the backend manages staff logins (handbook 9ag). Without a url the logins are
 * kept in memory (FakeStaffDirectory): fine for tests, never for a server (application-prod.yaml always sets it).
 */
@ConfigurationProperties("amracare.keycloak")
public record StaffProperties(Keycloak admin) {
    public record Keycloak(String url, @DefaultValue("amracare") String realm, @DefaultValue("amracare-backend") String clientId, String clientSecret) {}
}
