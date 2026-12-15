package in.amracare.identity;

import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import java.util.Optional;

/** Reads the caller from the validated Keycloak access token held by Spring Security. */
@Component
class SecurityCurrentUserProvider implements CurrentUserProvider {
    @Override public Optional<CurrentUser> current() {
        if (SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken jwt)
            return Optional.of(TokenClaims.toUser(jwt.getToken().getClaims()));
        return Optional.empty();
    }
}
