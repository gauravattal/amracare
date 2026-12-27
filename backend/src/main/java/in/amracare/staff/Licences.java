package in.amracare.staff;

import in.amracare.audit.AuditLog;
import in.amracare.identity.*;
import in.amracare.notification.NotificationRequest;
import in.amracare.notification.Notifications;
import in.amracare.shared.Ids;
import in.amracare.shared.IstClock;
import in.amracare.shared.Lang;
import in.amracare.shared.UserError;
import in.amracare.staff.LicenceDtos.*;
import in.amracare.tenancy.TenantScope;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * DEV-080 (handbook 9be, EC-55): staff licences. STAFF_MANAGE records licences and renewals and sees who is due; each
 * person sees their own. {@link #check} (the licence job, and after every change) reminds the person and the hospital
 * 60 and 15 days before a licence ends, and when it has ended holds back the role that needs it ({@link RoleHolds}),
 * until a renewal is recorded. A role with no licence on file is shown as missing but not held back.
 */
@Service
public class Licences implements RoleHolds {
    static final Map<Kind, Role> NEEDS = Map.of(Kind.NURSING_COUNCIL, Role.NURSE, Kind.PHARMACY_COUNCIL, Role.PHARMACIST, Kind.MEDICAL_COUNCIL, Role.DOCTOR);
    static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd-MM-yyyy");
    private static final long CACHE_MS = 60_000;
    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final Clock clock;
    private final Notifications notifications;
    private final Map<String, Held> cache = new ConcurrentHashMap<>();

    record Held(Set<Role> roles, long at) {}

    Licences(JdbcClient jdbc, AuditLog audit, Clock clock, Notifications notifications) {
        this.jdbc = jdbc; this.audit = audit; this.clock = clock; this.notifications = notifications;
    }

    // ---------------------------------------------------------------- RoleHolds (every request; role_hold has no RLS)

    @Override
    public Set<Role> held(UUID tenantId, String userId) {
        String key = tenantId + "|" + userId;
        long now = System.currentTimeMillis();
        var c = cache.get(key);
        if (c != null && now - c.at() < CACHE_MS) return c.roles();
        var roles = EnumSet.noneOf(Role.class);
        for (String r : jdbc.sql("SELECT role FROM role_hold WHERE tenant_id = ? AND user_id = ? AND held").params(tenantId, userId).query(String.class).list())
            roles.add(Role.valueOf(r.toUpperCase(Locale.ROOT)));
        var held = Set.copyOf(roles);
        cache.put(key, new Held(held, now));
        return held;
    }

    // ---------------------------------------------------------------- licences

    @Transactional(readOnly = true)
    public List<Licence> list(CurrentUser user, UUID branch) {
        Access.require(user, Permission.STAFF_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return licences(null);
    }

    @Transactional(readOnly = true)
    public Mine mine(CurrentUser user) {
        TenantScope.apply(jdbc, user.tenantId());
        UUID me = jdbc.sql("SELECT id FROM staff_member WHERE user_id = ?").param(user.userId()).query(UUID.class).optional().orElse(null);
        var held = jdbc.sql("SELECT role FROM role_hold WHERE tenant_id = ? AND user_id = ? AND held ORDER BY role").params(user.tenantId(), user.userId()).query(String.class).list();
        return new Mine(me == null ? List.of() : licences(me), held);
    }

    @Transactional
    public List<Licence> record(CurrentUser user, UUID branch, UUID staffId, NewLicence in) {
        Access.require(user, Permission.STAFF_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        if (jdbc.sql("SELECT count(*) FROM staff_member WHERE id = ?").param(staffId).query(Long.class).single() == 0)
            throw new UserError("staff-not-found", "That person is not on the staff list.");
        if (in.validUntil().isAfter(new IstClock(clock).today().plusYears(10))) throw new UserError("bad-validity", "A licence is valid for at most ten years.");
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO staff_licence (id, tenant_id, staff_id, kind, number, council, valid_until, created_at, created_by, created_name)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
            .params(id, user.tenantId(), staffId, in.kind().name(), in.number().strip(), in.council().strip(), in.validUntil(), Timestamp.from(clock.instant()),
                user.userId(), StaffNames.of(user)).update();
        jdbc.sql("INSERT INTO licence_tenant (tenant_id) VALUES (?) ON CONFLICT DO NOTHING").param(user.tenantId()).update();
        audit.record("staff.licence_recorded", "staff_member", staffId, branch, Map.of("kind", in.kind().name(), "valid_until", in.validUntil().toString()));
        check(user.tenantId());   // a renewal lifts a hold at once; an expired licence recorded late holds at once
        return licences(null);
    }

    /** Reminders and holds for one hospital. The tenant must be applied; joins the caller's transaction. Returns the reminders queued. */
    @Transactional(propagation = Propagation.REQUIRED)
    public int check(UUID tenant) {
        TenantScope.apply(jdbc, tenant);
        LocalDate today = new IstClock(clock).today();
        Instant now = clock.instant();
        String hospital = jdbc.sql("SELECT name FROM tenant WHERE id = ?").param(tenant).query(String.class).single();
        String hospitalPhone = jdbc.sql("SELECT phone FROM tenant WHERE id = ?").param(tenant).query(String.class).optional().orElse(null);
        int sent = 0;
        Map<String, Boolean> want = new HashMap<>();   // user|role -> held
        for (var l : licences(null)) {
            if (l.state() == State.MISSING) continue;
            String user = jdbc.sql("SELECT user_id FROM staff_member WHERE id = ?").param(l.staffId()).query(String.class).single();
            String key = user + "|" + l.role();
            want.merge(key, l.state() == State.EXPIRED, Boolean::logicalOr);
            String stage = switch (l.state()) { case DUE_60 -> "60"; case DUE_15 -> "15"; case EXPIRED -> "expired"; default -> null; };
            if (stage == null) continue;
            String phone = jdbc.sql("SELECT phone FROM staff_member WHERE id = ?").param(l.staffId()).query(String.class).single();
            var params = Map.of("hospital", hospital, "name", l.staffName(), "licence", label(l.kind()), "date", l.validUntil().format(DAY));
            String code = l.state() == State.EXPIRED ? "staff.licence_expired" : "staff.licence_due";
            notifications.send(new NotificationRequest(tenant, null, phone, Lang.EN, code, params, "licence:" + l.id() + ":" + stage));
            if (hospitalPhone != null)
                notifications.send(new NotificationRequest(tenant, null, hospitalPhone, Lang.EN, code, params, "licence:" + l.id() + ":" + stage + ":hospital"));
            sent++;
        }
        // holds: set what is wanted; lift holds no longer wanted
        var existing = jdbc.sql("SELECT user_id, role, held FROM role_hold WHERE tenant_id = ?").param(tenant)
            .query((rs, n) -> Map.entry(rs.getString(1) + "|" + rs.getString(2), rs.getBoolean(3))).list();
        Map<String, Boolean> have = new HashMap<>();
        for (var e : existing) have.put(e.getKey(), e.getValue());
        Set<String> keys = new HashSet<>(want.keySet());
        keys.addAll(have.keySet());
        for (String k : keys) {
            boolean w = want.getOrDefault(k, false);
            Boolean h = have.get(k);
            if (h != null && h == w) continue;
            String[] p = k.split("\\|");
            if (h == null)
                jdbc.sql("INSERT INTO role_hold (tenant_id, user_id, role, held, since, updated_at) VALUES (?, ?, ?, ?, ?, ?)")
                    .params(tenant, p[0], p[1], w, Timestamp.from(now), Timestamp.from(now)).update();
            else
                jdbc.sql("UPDATE role_hold SET held = ?, since = ?, updated_at = ? WHERE tenant_id = ? AND user_id = ? AND role = ?")
                    .params(w, Timestamp.from(now), Timestamp.from(now), tenant, p[0], p[1]).update();
            cache.remove(tenant + "|" + p[0]);
        }
        jdbc.sql("UPDATE licence_tenant SET checked_at = ? WHERE tenant_id = ?").params(Timestamp.from(now), tenant).update();
        return sent;
    }

    /** Each staff member's licence for each licensed role they have: the latest recorded, or MISSING. */
    private List<Licence> licences(UUID onlyStaff) {
        LocalDate today = new IstClock(clock).today();
        record M(UUID id, String name, String user, List<String> roles) {}
        var people = jdbc.sql("SELECT id, full_name, user_id, roles FROM staff_member WHERE status = 'ACTIVE'" + (onlyStaff == null ? "" : " AND id = ?") + " ORDER BY full_name")
            .params(onlyStaff == null ? new Object[0] : new Object[] {onlyStaff})
            .query((rs, n) -> new M(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), List.of((String[]) rs.getArray(4).getArray()))).list();
        List<Licence> out = new ArrayList<>();
        for (var m : people) {
            for (var need : NEEDS.entrySet()) {
                String role = need.getValue().name().toLowerCase(Locale.ROOT);
                if (!m.roles().contains(role)) continue;
                record L(UUID id, String number, String council, LocalDate until, String by, Instant at) {}
                var l = jdbc.sql("""
                        SELECT id, number, council, valid_until, created_name, created_at FROM staff_licence WHERE staff_id = ? AND kind = ?
                         ORDER BY valid_until DESC, created_at DESC LIMIT 1""").params(m.id(), need.getKey().name())
                    .query((rs, n) -> new L(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getObject(4, LocalDate.class), rs.getString(5),
                        rs.getTimestamp(6).toInstant())).optional();
                boolean held = jdbc.sql("SELECT count(*) FROM role_hold WHERE user_id = ? AND role = ? AND held").params(m.user(), role).query(Long.class).single() > 0;
                if (l.isEmpty()) { out.add(new Licence(null, m.id(), m.name(), need.getKey(), role, null, null, null, null, State.MISSING, held, null, null)); continue; }
                int days = (int) ChronoUnit.DAYS.between(today, l.get().until());
                State st = days < 0 ? State.EXPIRED : days <= 15 ? State.DUE_15 : days <= 60 ? State.DUE_60 : State.VALID;
                out.add(new Licence(l.get().id(), m.id(), m.name(), need.getKey(), role, l.get().number(), l.get().council(), l.get().until(), days, st, held,
                    l.get().by(), l.get().at()));
            }
        }
        return out;
    }

    static String label(Kind k) {
        return switch (k) { case NURSING_COUNCIL -> "nursing council licence"; case PHARMACY_COUNCIL -> "pharmacy council licence"; case MEDICAL_COUNCIL -> "medical council registration"; };
    }
}
