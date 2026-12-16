package in.amracare.identity;

import java.util.*;

/**
 * Turns access-token claims into a CurrentUser. Fails closed: a token without a valid
 * tenant, without a facility or without any known role is refused, never given defaults.
 * Claims (set by mappers in infra/keycloak/amracare-realm.json):
 *   sub, tenant_id, facility_ids (list), realm_access.roles (list); azp must not be the patient app
 */
public final class TokenClaims {
    private TokenClaims() {}

    public static CurrentUser toUser(Map<String, Object> claims) {
        String sub = str(claims.get("sub")).orElseThrow(() -> refuse("no subject"));
        // Patient-app tokens never open staff endpoints, even if a patient account were given hospital attributes.
        if (PatientClaims.CLIENT.equals(claims.get("azp"))) throw refuse("patient-app token");
        UUID tenant = str(claims.get("tenant_id")).flatMap(TokenClaims::uuid).orElseThrow(() -> refuse("no valid tenant_id"));
        Set<UUID> facilities = new HashSet<>();
        for (Object f : list(claims.get("facility_ids")))
            facilities.add(str(f).flatMap(TokenClaims::uuid).orElseThrow(() -> refuse("bad facility id")));
        if (facilities.isEmpty()) throw refuse("no facility");
        Set<Role> roles = EnumSet.noneOf(Role.class);
        if (claims.get("realm_access") instanceof Map<?, ?> ra)
            for (Object r : list(ra.get("roles"))) str(r).flatMap(Role::fromClaim).ifPresent(roles::add);
        if (roles.isEmpty()) throw refuse("no AmraCare role");
        return new CurrentUser(sub, tenant, facilities, roles);
    }

    public static final class InvalidToken extends RuntimeException {
        public InvalidToken(String m) { super(m); }
    }
    private static InvalidToken refuse(String why) { return new InvalidToken("token refused: " + why); }
    private static Optional<String> str(Object o) { return o instanceof String s && !s.isBlank() ? Optional.of(s) : Optional.empty(); }
    private static List<?> list(Object o) { return o instanceof Collection<?> c ? List.copyOf(c) : List.of(); }
    private static Optional<UUID> uuid(String s) {
        try { return Optional.of(UUID.fromString(s)); } catch (IllegalArgumentException e) { return Optional.empty(); }
    }
}
