package in.amracare.identity;

import jakarta.validation.constraints.NotNull;

import java.util.List;
import java.util.UUID;

/**
 * Who is signed in, for the apps to build their menus: GET /api/me.
 * roles use the Keycloak names ("reception", "platform-ops"); permissions are the Permission names the roles give.
 * Permissions apply only at the listed facilities (Access.can checks both). facilities adds each branch's name
 * (facilityIds is kept for apps already in use).
 */
public record MeResponse(
        @NotNull String userId,
        @NotNull UUID tenantId,
        @NotNull List<UUID> facilityIds,
        @NotNull List<String> roles,
        @NotNull List<String> permissions,
        @NotNull List<Branch> facilities) {

    /** A branch the user works at, with its name for the branch switch. */
    public record Branch(@NotNull UUID id, @NotNull String name) {}

    static MeResponse of(CurrentUser u, List<Branch> named) {
        // Every branch in the token appears; one missing from the database is shown by id rather than hidden.
        var byId = new java.util.HashMap<UUID, Branch>();
        named.forEach(b -> byId.put(b.id(), b));
        List<Branch> branches = u.facilityIds().stream().map(id -> byId.getOrDefault(id, new Branch(id, id.toString())))
            .sorted(java.util.Comparator.comparing(Branch::name).thenComparing(Branch::id)).toList();
        return new MeResponse(u.userId(), u.tenantId(),
            u.facilityIds().stream().sorted().toList(),
            u.roles().stream().map(Role::claimName).sorted().toList(),
            u.roles().stream().flatMap(r -> r.permissions().stream()).map(Enum::name).distinct().sorted().toList(),
            branches);
    }
}
