package in.amracare.identity;

import java.util.UUID;

/** The single place that answers "may this person do this, at this branch?". */
public final class Access {
    private Access() {}

    public static boolean can(CurrentUser user, Permission p, UUID facilityId) {
        if (user == null || facilityId == null || !user.facilityIds().contains(facilityId)) return false;
        return user.roles().stream().anyMatch(r -> r.permissions().contains(p));
    }

    public static void require(CurrentUser user, Permission p, UUID facilityId) {
        if (!can(user, p, facilityId)) throw new Denied(p);
    }

    /**
     * For platform-wide actions that belong to no branch (OPS_MANAGE): checks the permission only.
     * Never use this for hospital data; use require(user, permission, facilityId).
     */
    public static void requirePlatform(CurrentUser user, Permission p) {
        if (user == null || user.roles().stream().noneMatch(r -> r.permissions().contains(p))) throw new Denied(p);
    }

    /**
     * DEV-021: whether this person may give, take or change the roles of others' owner and admin logins: owners only
     * (admins manage the other staff). Staff management asks here, never by reading roles itself.
     */
    public static boolean managesOwnersAndAdmins(CurrentUser user) {
        return user != null && user.roles().contains(Role.OWNER);
    }

    /** Becomes HTTP 403 with an RFC 9457 body naming the missing permission. */
    public static final class Denied extends RuntimeException {
        public final Permission permission;
        Denied(Permission p) { super("not allowed: " + p); this.permission = p; }
    }
}
