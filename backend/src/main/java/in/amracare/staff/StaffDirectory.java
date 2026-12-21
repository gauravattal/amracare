package in.amracare.staff;

import java.util.Set;
import java.util.UUID;

/**
 * Staff logins in Keycloak (DEV-020/021, handbook 9ag). The login carries the hospital (tenant_id), the branches
 * (facility_ids), the mobile that gets the sign-in code (phone_number) and the realm roles. Only hospital staff roles
 * are ever set here: never platform-ops or patient.
 *
 * KeycloakStaffDirectory talks to Keycloak with the backend's service account; FakeStaffDirectory keeps logins in
 * memory when no Keycloak admin address is configured (tests, local runs without Keycloak).
 */
public interface StaffDirectory {
    Set<String> STAFF_ROLES = Set.of("reception", "doctor", "nurse", "pharmacist", "billing", "admin", "owner");

    record Login(String username, String fullName, String phone, UUID tenantId, Set<UUID> branches, Set<String> roles) {
        public Login {
            branches = Set.copyOf(branches);
            roles = Set.copyOf(roles);
            if (!STAFF_ROLES.containsAll(roles) || roles.isEmpty()) throw new IllegalArgumentException("not staff roles: " + roles);
        }
    }

    /** Creates a login, enabled with this password, or disabled and without one (password null: an invitation). Returns its id. */
    String create(Login login, String password);

    /** Sets name, mobile, branches and staff roles (other roles are left alone). */
    void update(String userId, Login login);

    /** Sets a new password (the realm's password policy applies: UserError "weak-password"). */
    void setPassword(String userId, String password);

    /** Turns a login on or off; turning it off also ends its sessions. */
    void setEnabled(String userId, boolean enabled);

    /** Whether a login name is used by any login of any hospital. */
    boolean usernameTaken(String username);
}
