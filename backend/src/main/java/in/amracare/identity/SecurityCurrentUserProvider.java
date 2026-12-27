package in.amracare.identity;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import java.util.EnumSet;
import java.util.Optional;

/** Reads the caller from the validated Keycloak access token held by Spring Security. */
@Component
class SecurityCurrentUserProvider implements CurrentUserProvider {
    private final ObjectProvider<RoleHolds> holds;

    SecurityCurrentUserProvider(ObjectProvider<RoleHolds> holds) { this.holds = holds; }

    @Override public Optional<CurrentUser> current() {
        if (SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken jwt) {
            CurrentUser u = TokenClaims.toUser(jwt.getToken().getClaims());
            var h = holds.getIfAvailable();
            if (h == null || u.tenantId() == null || u.roles().isEmpty()) return Optional.of(u);
            var held = h.held(u.tenantId(), u.userId());   // DEV-080 (EC-55): a role whose licence expired is not used
            if (held.isEmpty()) return Optional.of(u);
            var keep = EnumSet.noneOf(Role.class);
            for (Role r : u.roles()) if (!held.contains(r)) keep.add(r);
            return Optional.of(new CurrentUser(u.userId(), u.tenantId(), u.facilityIds(), keep));
        }
        return Optional.empty();
    }
}
