package in.amracare.identity;

import java.util.Optional;

/** Who is making the current request. Empty for scheduled jobs and unauthenticated calls. */
@FunctionalInterface
public interface CurrentUserProvider {
    Optional<CurrentUser> current();
}
