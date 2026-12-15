package in.amracare.identity;

import jakarta.validation.constraints.NotNull;

import java.util.List;
import java.util.UUID;

/**
 * Who is signed in, for the apps to build their menus: GET /api/me.
 * roles use the Keycloak names ("reception", "platform-ops"); permissions are the Permission names the roles give.
 * Permissions apply only at the listed facilities (Access.can checks both).
 */
public record MeResponse(
        @NotNull String userId,
        @NotNull UUID tenantId,
        @NotNull List<UUID> facilityIds,
        @NotNull List<String> roles,
        @NotNull List<String> permissions) {

    static MeResponse of(CurrentUser u) {
        return new MeResponse(u.userId(), u.tenantId(),
            u.facilityIds().stream().sorted().toList(),
            u.roles().stream().map(Role::claimName).sorted().toList(),
            u.roles().stream().flatMap(r -> r.permissions().stream()).map(Enum::name).distinct().sorted().toList());
    }
}
