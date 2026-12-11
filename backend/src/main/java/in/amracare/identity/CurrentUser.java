package in.amracare.identity;

import java.util.Set;
import java.util.UUID;

/** Who is calling: from the access token, never from the request body. */
public record CurrentUser(String userId, UUID tenantId, Set<UUID> facilityIds, Set<Role> roles) {
    public CurrentUser {
        facilityIds = Set.copyOf(facilityIds);
        roles = Set.copyOf(roles);
    }
}
