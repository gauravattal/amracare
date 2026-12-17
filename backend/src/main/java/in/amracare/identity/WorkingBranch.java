package in.amracare.identity;

import in.amracare.shared.UserError;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.UUID;

/**
 * The branch a staff request is made at (DEV-022). The apps send the chosen branch as X-Facility-Id; it must be
 * one of the branches in the user's token. A user with exactly one branch may leave the header out.
 * Permission checks then use this branch: Access.require(user, permission, branch.current(user)).
 */
@Component
public class WorkingBranch {
    public static final String HEADER = "X-Facility-Id";

    public UUID current(CurrentUser user) {
        String raw = request() == null ? null : request().getHeader(HEADER);
        if (raw == null || raw.isBlank()) {
            if (user.facilityIds().size() == 1) return user.facilityIds().iterator().next();
            throw new UserError("branch-required", "Choose the branch you are working at.");
        }
        UUID id;
        try { id = UUID.fromString(raw.strip()); } catch (IllegalArgumentException e) {
            throw new UserError("branch-not-allowed", "That branch is not one of yours.");
        }
        if (!user.facilityIds().contains(id)) throw new UserError("branch-not-allowed", "That branch is not one of yours.");
        return id;
    }

    private static HttpServletRequest request() {
        return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes a ? a.getRequest() : null;
    }
}
