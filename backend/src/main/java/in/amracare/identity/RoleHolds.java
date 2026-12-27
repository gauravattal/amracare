package in.amracare.identity;

import java.util.Set;
import java.util.UUID;

/**
 * DEV-080 (EC-55): roles a signed-in user holds in Keycloak but may not use now (a licence the role needs has
 * expired). Implemented by the staff module; {@link SecurityCurrentUserProvider} takes these roles out of the
 * {@link CurrentUser}, so every permission check sees the user without them.
 */
public interface RoleHolds {
    Set<Role> held(UUID tenantId, String userId);
}
