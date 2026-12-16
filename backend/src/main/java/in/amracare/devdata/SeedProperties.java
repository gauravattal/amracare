package in.amracare.devdata;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * amracare.seed.* (profiles local and ci only).
 * @param enabled     the seed beans exist at all (never in production)
 * @param run         seed at start-up, then exit (the "one command": --amracare.seed.run=true)
 * @param patients    how many made-up patients (default 5000)
 * @param randomSeed  same number = same people
 * @param staffPassword password for the demo.<role> staff logins (required when Keycloak is set)
 * @param exportPath  if set, every generated person is also written there as JSON (for tests of later modules)
 * @param keycloak    admin access to create logins; empty url = skip logins
 */
@ConfigurationProperties("amracare.seed")
public record SeedProperties(boolean enabled, boolean run, Integer patients, Long randomSeed, String staffPassword,
                             String exportPath, Keycloak keycloak) {
    public record Keycloak(String url, String realm, String adminUser, String adminPassword, Integer patientLogins) {}

    int patientCount() { return patients == null ? 5000 : patients; }
    long seed() { return randomSeed == null ? 42L : randomSeed; }
    boolean keycloakSet() { return keycloak != null && keycloak.url() != null && !keycloak.url().isBlank(); }
    int patientLoginCount() { return keycloak == null || keycloak.patientLogins() == null ? 5 : keycloak.patientLogins(); }
    String realm() { return keycloak == null || keycloak.realm() == null ? "amracare" : keycloak.realm(); }
}
