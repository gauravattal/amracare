package in.amracare.identity;

import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/**
 * DEV-030: the signed-in staff member's name as Keycloak gives it ("name", else "preferred_username"), for records that
 * show who wrote or signed them. Falls back to the user id.
 */
public final class StaffNames {
    private StaffNames() {}

    public static String of(CurrentUser user) {
        if (SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken jwt) {
            for (String claim : new String[]{"name", "preferred_username"}) {
                if (jwt.getToken().getClaims().get(claim) instanceof String s && !s.isBlank()) return s.strip();
            }
        }
        return user.userId();
    }
}
