package in.amracare.staff;

import in.amracare.audit.AuditLog;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.identity.StaffNames;
import in.amracare.notification.NotificationRequest;
import in.amracare.notification.Notifications;
import in.amracare.shared.IndianMobile;
import in.amracare.shared.Lang;
import in.amracare.shared.Refused;
import in.amracare.shared.UserError;
import in.amracare.staff.StaffDtos.*;
import in.amracare.tenancy.TenantScope;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * DEV-021 (handbook 9ah): the hospital's staff logins. STAFF_MANAGE (admins, owners) invites, changes, disables and
 * turns them back on; every change is audited on the staff member. Owners alone give, take or change owner and admin
 * logins. Nobody turns off their own login; the hospital always keeps an active owner. Keycloak is changed last, in
 * the same transaction as staff_member.
 */
@Service
public class Staff {
    static final Duration LINK_VALID = Duration.ofHours(72);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Set<StaffRole> HIGH = EnumSet.of(StaffRole.owner, StaffRole.admin);
    private final JdbcClient jdbc;
    private final StaffDirectory directory;
    private final Notifications notifications;
    private final AuditLog audit;
    private final Clock clock;
    private final String publicUrl;
    private final JsonMapper json = JsonMapper.builder().build();

    Staff(JdbcClient jdbc, StaffDirectory directory, Notifications notifications, AuditLog audit, Clock clock,
          @Value("${amracare.links.public-url:http://localhost:5173}") String publicUrl) {
        this.jdbc = jdbc; this.directory = directory; this.notifications = notifications; this.audit = audit; this.clock = clock;
        this.publicUrl = publicUrl.replaceAll("/$", "");
    }

    private record Row(UUID id, String userId, String username, String fullName, String phone, Set<StaffRole> roles, List<UUID> branches,
                       StaffStatus status, UUID doctorId, int version, boolean joined) {}

    private void enter(CurrentUser user, UUID branch) {
        Access.require(user, Permission.STAFF_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
    }

    // ---------------------------------------------------------------- reading

    @Transactional
    public List<StaffMember> list(CurrentUser user, UUID branch) {
        enter(user, branch);
        return jdbc.sql(SELECT + " ORDER BY s.status = 'DISABLED', s.full_name").query((rs, n) -> member(rs, user)).list();
    }

    @Transactional
    public List<StaffChange> history(CurrentUser user, UUID branch, UUID id) {
        enter(user, branch);
        get(id);
        return jdbc.sql("SELECT occurred_at, action, details FROM audit_event WHERE entity_type = 'staff_member' AND entity_id = ? ORDER BY occurred_at DESC LIMIT 200")
            .param(id).query((rs, n) -> {
                Map<String, Object> d = details(rs.getString(3));
                return new StaffChange(rs.getTimestamp(1).toInstant(), rs.getString(2), String.valueOf(d.getOrDefault("by", "")), d);
            }).list();
    }

    // ---------------------------------------------------------------- invite

    @Transactional
    public StaffMember invite(CurrentUser user, UUID branch, InviteStaff in) {
        enter(user, branch);
        Set<StaffRole> roles = EnumSet.copyOf(in.roles());
        if (!Collections.disjoint(roles, HIGH) && !Access.managesOwnersAndAdmins(user))
            throw new Refused("staff-owner-only", "Only an owner can give the owner or admin role.");
        String phone = mobile(in.phone());
        List<UUID> branches = branches(in.branchIds());
        String code = jdbc.sql("SELECT code FROM tenant WHERE id = current_tenant()").query(String.class).single();
        String login = in.loginName() == null ? "" : in.loginName().strip().toLowerCase(Locale.ROOT);
        if (!login.matches("[a-z][a-z0-9._-]{1,30}"))
            throw new UserError("bad-login-name", "A login name is 2 to 31 small letters, digits, dots or dashes, starting with a letter, like rita.");
        String username = code + "." + login;
        if (jdbc.sql("SELECT count(*) FROM staff_member WHERE username = ?").param(username).query(Long.class).single() > 0 || directory.usernameTaken(username))
            throw new UserError("login-name-taken", "This login name is already used. Choose another, like " + login + "2.");
        doctorFree(in.doctorId(), roles, null);
        String name = StaffNames.of(user);
        UUID id = UUID.randomUUID();
        String userId = directory.create(new StaffDirectory.Login(username, in.fullName().strip(), phone, user.tenantId(), new HashSet<>(branches), names(roles)), null);
        try {
            jdbc.sql("""
                    INSERT INTO staff_member (id, tenant_id, user_id, username, full_name, phone, roles, branch_ids, status, doctor_id, created_at, created_by, created_name)
                    VALUES (?, current_tenant(), ?, ?, ?, ?, CAST(? AS text[]), CAST(? AS uuid[]), 'INVITED', ?, ?, ?, ?)""")
                .params(id, userId, username, in.fullName().strip(), phone, roleArray(roles), StaffMembers.array(branches), in.doctorId(),
                    Timestamp.from(clock.instant()), user.userId(), name).update();
        } catch (DuplicateKeyException e) {
            directory.setEnabled(userId, false);
            throw new UserError("login-name-taken", "This login name is already used.");
        }
        linkDoctor(in.doctorId(), userId, null);
        audit.record("staff.invited", "staff_member", id, branch, Map.of("by", name, "username", username, "roles", roleList(roles),
            "branches", branches.size(), "phoneEnd", phone.substring(phone.length() - 4)));
        sendLink(user, id, username, in.fullName().strip(), phone, Lang.of(in.lang().name()), name);
        return get(id, user);
    }

    /** A new link to choose a password: for an invitation that was missed, or a forgotten password. Earlier links stop working. */
    @Transactional
    public StaffMember resendLink(CurrentUser user, UUID branch, UUID id, SendLink in) {
        enter(user, branch);
        Row r = get(id);
        if (r.status() == StaffStatus.DISABLED) throw new UserError("staff-disabled", "Turn the login on first.");
        guardHigh(user, r.roles(), r.roles());
        String name = StaffNames.of(user);
        sendLink(user, id, r.username(), r.fullName(), r.phone(), Lang.of(in.lang().name()), name);
        audit.record("staff.link_sent", "staff_member", id, branch, Map.of("by", name, "phoneEnd", r.phone().substring(r.phone().length() - 4)));
        return get(id, user);
    }

    private void sendLink(CurrentUser user, UUID staffId, String username, String fullName, String phone, Lang lang, String by) {
        Instant now = clock.instant();
        jdbc.sql("UPDATE staff_invite SET used_at = ? WHERE staff_id = ? AND used_at IS NULL").params(Timestamp.from(now), staffId).update();
        byte[] raw = new byte[24];
        RANDOM.nextBytes(raw);
        String code = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        jdbc.sql("""
                INSERT INTO staff_invite (id, tenant_id, staff_id, code_hash, lang, created_at, created_by, expires_at)
                VALUES (?, current_tenant(), ?, ?, ?, ?, ?, ?)""")
            .params(UUID.randomUUID(), staffId, sha256(code), lang.code(), Timestamp.from(now), user.userId(), Timestamp.from(now.plus(LINK_VALID))).update();
        notifications.send(new NotificationRequest(user.tenantId(), null, phone, lang, "staff.invite", Map.of(
            "hospital", hospital(), "who", by, "username", username, "link", publicUrl + "/api/join/" + code), null));
    }

    // ---------------------------------------------------------------- change

    @Transactional
    public StaffMember update(CurrentUser user, UUID branch, UUID id, UpdateStaff in) {
        enter(user, branch);
        Row r = get(id);
        if (r.version() != in.version()) throw new UserError("changed-by-someone-else", "Someone else changed this just now. Reload and try again.");
        Set<StaffRole> roles = EnumSet.copyOf(in.roles());
        guardHigh(user, r.roles(), roles);
        if (r.userId().equals(user.userId()) && r.roles().contains(StaffRole.owner) && !roles.contains(StaffRole.owner))
            throw new UserError("staff-self", "You cannot take away your own owner role. Ask another owner.");
        if (r.roles().contains(StaffRole.owner) && !roles.contains(StaffRole.owner)) lastOwner(id);
        String phone = mobile(in.phone());
        List<UUID> branches = branches(in.branchIds());
        doctorFree(in.doctorId(), roles, id);
        String name = StaffNames.of(user);
        jdbc.sql("""
                UPDATE staff_member SET full_name = ?, phone = ?, roles = CAST(? AS text[]), branch_ids = CAST(? AS uuid[]), doctor_id = ?,
                  updated_at = ?, updated_by = ?, updated_name = ?, version = version + 1 WHERE id = ?""")
            .params(in.fullName().strip(), phone, roleArray(roles), StaffMembers.array(branches), in.doctorId(), Timestamp.from(clock.instant()),
                user.userId(), name, id).update();
        linkDoctor(in.doctorId(), r.userId(), r.doctorId());
        directory.update(r.userId(), new StaffDirectory.Login(r.username(), in.fullName().strip(), phone, user.tenantId(), new HashSet<>(branches), names(roles)));
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("by", name);
        if (!r.roles().equals(roles)) { d.put("rolesBefore", roleList(r.roles())); d.put("roles", roleList(roles)); }
        if (!new HashSet<>(r.branches()).equals(new HashSet<>(branches))) { d.put("branchesBefore", r.branches().size()); d.put("branches", branches.size()); }
        if (!r.phone().equals(phone)) { d.put("phoneEndBefore", end(r.phone())); d.put("phoneEnd", end(phone)); }
        if (!r.fullName().equals(in.fullName().strip())) d.put("name", in.fullName().strip());
        if (!Objects.equals(r.doctorId(), in.doctorId())) d.put("doctor", in.doctorId() == null ? "none" : in.doctorId().toString());
        audit.record("staff.updated", "staff_member", id, branch, d);
        if (!r.phone().equals(phone))   // sign-in codes go elsewhere now: the old number is told
            notifications.send(new NotificationRequest(user.tenantId(), null, r.phone(), Lang.EN, "staff.phone_changed",
                Map.of("hospital", hospital(), "name", r.fullName(), "phoneEnd", end(phone)), null));
        return get(id, user);
    }

    @Transactional
    public StaffMember disable(CurrentUser user, UUID branch, UUID id, DisableStaff in) {
        enter(user, branch);
        Row r = get(id);
        if (r.userId().equals(user.userId())) throw new UserError("staff-self", "You cannot turn off your own login.");
        guardHigh(user, r.roles(), r.roles());
        if (r.status() == StaffStatus.DISABLED) return get(id, user);
        if (r.roles().contains(StaffRole.owner)) lastOwner(id);
        String name = StaffNames.of(user);
        jdbc.sql("UPDATE staff_member SET status = 'DISABLED', disabled_reason = ?, updated_at = ?, updated_by = ?, updated_name = ?, version = version + 1 WHERE id = ?")
            .params(in.reason().strip(), Timestamp.from(clock.instant()), user.userId(), name, id).update();
        jdbc.sql("UPDATE staff_invite SET used_at = ? WHERE staff_id = ? AND used_at IS NULL").params(Timestamp.from(clock.instant()), id).update();
        directory.setEnabled(r.userId(), false);                              // also ends their sessions
        audit.record("staff.disabled", "staff_member", id, branch, Map.of("by", name, "reason", in.reason().strip()));
        return get(id, user);
    }

    @Transactional
    public StaffMember enable(CurrentUser user, UUID branch, UUID id) {
        enter(user, branch);
        Row r = get(id);
        guardHigh(user, r.roles(), r.roles());
        if (r.status() != StaffStatus.DISABLED) return get(id, user);
        String name = StaffNames.of(user);
        String status = r.joined() ? "ACTIVE" : "INVITED";
        jdbc.sql("UPDATE staff_member SET status = ?, disabled_reason = NULL, updated_at = ?, updated_by = ?, updated_name = ?, version = version + 1 WHERE id = ?")
            .params(status, Timestamp.from(clock.instant()), user.userId(), name, id).update();
        if (r.joined()) directory.setEnabled(r.userId(), true);              // an invitation stays off until its password is chosen
        audit.record("staff.enabled", "staff_member", id, branch, Map.of("by", name, "status", status));
        return get(id, user);
    }

    // ---------------------------------------------------------------- rules

    /** Owner and admin logins, before or after the change, are an owner's business. */
    private static void guardHigh(CurrentUser user, Set<StaffRole> before, Set<StaffRole> after) {
        if ((!Collections.disjoint(before, HIGH) || !Collections.disjoint(after, HIGH)) && !Access.managesOwnersAndAdmins(user))
            throw new Refused("staff-owner-only", "Only an owner can change owner or admin logins.");
    }

    private void lastOwner(UUID except) {
        long others = jdbc.sql("SELECT count(*) FROM staff_member WHERE 'owner' = ANY(roles) AND status = 'ACTIVE' AND id <> ?")
            .param(except).query(Long.class).single();
        if (others == 0) throw new UserError("last-owner", "The hospital needs at least one active owner. Make someone else owner first.");
    }

    private List<UUID> branches(List<UUID> ids) {
        var unique = new ArrayList<>(new LinkedHashSet<>(ids));
        long found = jdbc.sql("SELECT count(*) FROM facility WHERE active AND id = ANY(CAST(? AS uuid[]))").param(StaffMembers.array(unique)).query(Long.class).single();
        if (found != unique.size()) throw new UserError("staff-branch", "Choose open branches of this hospital.");
        return unique;
    }

    private void doctorFree(UUID doctorId, Set<StaffRole> roles, UUID self) {
        if (doctorId == null) return;
        if (!roles.contains(StaffRole.doctor)) throw new UserError("staff-doctor-role", "Only a login with the doctor role can be linked to a doctor.");
        if (jdbc.sql("SELECT count(*) FROM doctor WHERE id = ?").param(doctorId).query(Long.class).single() == 0)
            throw new UserError("doctor-not-found", "That doctor was not found.");
        if (jdbc.sql("SELECT count(*) FROM staff_member WHERE doctor_id = ? AND id IS DISTINCT FROM ?").params(doctorId, self).query(Long.class).single() > 0)
            throw new UserError("doctor-linked", "This doctor already has a login.");
    }

    /** doctor.user_id is the doctor's own login (their sessions, their queue: DEV-025/027). */
    private void linkDoctor(UUID doctorId, String userId, UUID before) {
        if (Objects.equals(doctorId, before)) return;
        if (before != null) jdbc.sql("UPDATE doctor SET user_id = NULL WHERE id = ? AND user_id = ?").params(before, userId).update();
        if (doctorId != null) jdbc.sql("UPDATE doctor SET user_id = ? WHERE id = ?").params(userId, doctorId).update();
    }

    private static String mobile(String typed) {
        return IndianMobile.parse(typed).map(IndianMobile::e164).orElseThrow(() -> new UserError("bad-phone", "Enter a 10-digit Indian mobile number."));
    }

    // ---------------------------------------------------------------- helpers

    private static final String SELECT = """
        SELECT s.*, d.full_name AS doctor_name,
               (SELECT max(i.expires_at) FROM staff_invite i WHERE i.staff_id = s.id AND i.used_at IS NULL) AS link_expires
        FROM staff_member s LEFT JOIN doctor d ON d.id = s.doctor_id""";

    private Row get(UUID id) {
        return jdbc.sql("SELECT * FROM staff_member WHERE id = ? FOR UPDATE").param(id).query((rs, n) -> new Row(rs.getObject("id", UUID.class),
                rs.getString("user_id"), rs.getString("username"), rs.getString("full_name"), rs.getString("phone"), roles(rs),
                Arrays.asList((UUID[]) rs.getArray("branch_ids").getArray()), StaffStatus.valueOf(rs.getString("status")),
                rs.getObject("doctor_id", UUID.class), rs.getInt("version"), rs.getTimestamp("joined_at") != null))
            .optional().orElseThrow(() -> new UserError("staff-not-found", "No such staff member."));
    }

    private StaffMember get(UUID id, CurrentUser user) {
        return jdbc.sql(SELECT + " WHERE s.id = ?").param(id).query((rs, n) -> member(rs, user)).single();
    }

    private StaffMember member(ResultSet rs, CurrentUser user) throws SQLException {
        var link = rs.getTimestamp("link_expires");
        var updated = rs.getTimestamp("updated_at");
        return new StaffMember(rs.getObject("id", UUID.class), rs.getString("username"), rs.getString("full_name"), rs.getString("phone"),
            new ArrayList<>(roles(rs)), Arrays.asList((UUID[]) rs.getArray("branch_ids").getArray()), StaffStatus.valueOf(rs.getString("status")),
            rs.getObject("doctor_id", UUID.class), rs.getString("doctor_name"), rs.getString("disabled_reason"),
            link == null || !clock.instant().isBefore(link.toInstant()) ? null : link.toInstant(),
            rs.getTimestamp("created_at").toInstant(), rs.getString("created_name"), updated == null ? null : updated.toInstant(),
            rs.getString("updated_name"), rs.getInt("version"), user.userId().equals(rs.getString("user_id")));
    }

    private static Set<StaffRole> roles(ResultSet rs) throws SQLException {
        Set<StaffRole> out = EnumSet.noneOf(StaffRole.class);
        for (String r : (String[]) rs.getArray("roles").getArray()) out.add(StaffRole.valueOf(r));
        return out;
    }
    private static Set<String> names(Set<StaffRole> roles) { Set<String> s = new HashSet<>(); roles.forEach(r -> s.add(r.name())); return s; }
    private static List<String> roleList(Set<StaffRole> roles) { return roles.stream().map(Enum::name).toList(); }
    private static String roleArray(Set<StaffRole> roles) { return "{" + String.join(",", roleList(roles)) + "}"; }
    private static String end(String phone) { return phone.substring(phone.length() - 4); }
    private String hospital() { return jdbc.sql("SELECT name FROM tenant WHERE id = current_tenant()").query(String.class).single(); }

    @SuppressWarnings("unchecked")
    private Map<String, Object> details(String s) {
        try { return s == null ? Map.of() : json.readValue(s, Map.class); } catch (RuntimeException e) { return Map.of(); }
    }

    static String sha256(String s) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
