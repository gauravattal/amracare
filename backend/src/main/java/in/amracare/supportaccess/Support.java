package in.amracare.supportaccess;

import in.amracare.audit.AuditLog;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.identity.StaffNames;
import in.amracare.shared.IstClock;
import in.amracare.shared.Refused;
import in.amracare.shared.UserError;
import in.amracare.supportaccess.SupportDtos.*;
import in.amracare.tenancy.TenantScope;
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
import java.time.LocalDate;
import java.util.*;

/**
 * DEV-048, EC-68 (handbook 9ae): AmraCare support sees a hospital only with its owner's approval, for a limited time,
 * read-only, and every view goes into the hospital's own audit log as "support:<engineer>".
 * <ul>
 *   <li>Owner (SUPPORT_GRANT): makes a grant (reason, scope, 1–72 hours) and gives its one-time code to support;
 *       sees what support looked at; ends it at any time.</li>
 *   <li>Engineer (OPS_MANAGE, platform-ops): enters the code, which binds the grant to them alone; then reads the
 *       hospital's overview, message problems and recent activity, and, only with the PATIENTS scope, looks patients up.
 *       Nothing in the console changes the hospital's data.</li>
 * </ul>
 */
@Service
public class Support {
    static final Set<Integer> HOURS = Set.of(1, 4, 8, 24, 72);
    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";   // no 0/O, 1/I: read out on the phone
    private static final SecureRandom RANDOM = new SecureRandom();
    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final Clock clock;
    private final JsonMapper json = JsonMapper.builder().build();

    Support(JdbcClient jdbc, AuditLog audit, Clock clock) { this.jdbc = jdbc; this.audit = audit; this.clock = clock; }

    static String sha256(String s) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    /** The code as typed ("k7q2-m9xd 3h5p") to its stored form. */
    static String normal(String code) { return code == null ? "" : code.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", ""); }
    static String newCode() {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 12; i++) { if (i > 0 && i % 4 == 0) b.append('-'); b.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length()))); }
        return b.toString();
    }

    // ================================================================ the hospital's owner

    @Transactional
    public List<SupportGrant> grants(CurrentUser user, UUID branch) {
        Access.require(user, Permission.SUPPORT_GRANT, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return jdbc.sql("SELECT * FROM support_grant ORDER BY created_at DESC LIMIT 100").query(this::grant).list();
    }

    @Transactional
    public SupportGrantCreated create(CurrentUser user, UUID branch, NewSupportGrant in) {
        Access.require(user, Permission.SUPPORT_GRANT, branch);
        if (!HOURS.contains(in.hours())) throw new UserError("support-hours", "Choose 1, 4, 8, 24 or 72 hours.");
        TenantScope.apply(jdbc, user.tenantId());
        if (jdbc.sql("SELECT count(*) FROM support_grant WHERE revoked_at IS NULL AND ends_at > ?").param(Timestamp.from(clock.instant()))
                .query(Long.class).single() > 0)
            throw new UserError("support-grant-active", "Support can already see the hospital. End that access first.");
        String code = newCode();
        UUID id = UUID.randomUUID();
        Instant now = clock.instant();
        jdbc.sql("""
                INSERT INTO support_grant (id, tenant_id, reason, scope, code_hash, created_at, created_by, created_name, ends_at)
                VALUES (?, current_tenant(), ?, ?, ?, ?, ?, ?, ?)""")
            .params(id, in.reason().strip(), in.scope().name(), sha256(normal(code)), Timestamp.from(now), user.userId(), StaffNames.of(user),
                Timestamp.from(now.plus(Duration.ofHours(in.hours())))).update();
        audit.record("support.access_granted", "support_grant", id, branch, Map.of("scope", in.scope().name(), "hours", in.hours()));
        return new SupportGrantCreated(get(id), code);
    }

    @Transactional
    public SupportGrant revoke(CurrentUser user, UUID branch, UUID id) {
        Access.require(user, Permission.SUPPORT_GRANT, branch);
        TenantScope.apply(jdbc, user.tenantId());
        int n = jdbc.sql("UPDATE support_grant SET revoked_at = ?, revoked_by = ? WHERE id = ? AND revoked_at IS NULL")
            .params(Timestamp.from(clock.instant()), user.userId(), id).update();
        if (n == 0) throw new UserError("support-grant-not-found", "No such access, or it was ended already.");
        audit.record("support.access_ended", "support_grant", id, branch, Map.of());
        return get(id);
    }

    /** What support did with this grant, newest first, from the hospital's own audit log. */
    @Transactional
    public List<SupportActivity> activity(CurrentUser user, UUID branch, UUID id) {
        Access.require(user, Permission.SUPPORT_GRANT, branch);
        TenantScope.apply(jdbc, user.tenantId());
        var g = get(id);
        return jdbc.sql("""
                SELECT occurred_at, action, details FROM audit_event
                WHERE actor_id LIKE 'support:%' AND details->>'grant' = ? ORDER BY occurred_at DESC LIMIT 500""")
            .param(id.toString())
            .query((rs, n) -> new SupportActivity(rs.getTimestamp(1).toInstant(), g.claimedName() == null ? "" : g.claimedName(), rs.getString(2),
                details(rs.getString(3)))).list();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> details(String s) {
        try { return s == null ? Map.of() : json.readValue(s, Map.class); } catch (RuntimeException e) { return Map.of(); }
    }

    private SupportGrant get(UUID id) {
        return jdbc.sql("SELECT * FROM support_grant WHERE id = ?").param(id).query(this::grant).optional()
            .orElseThrow(() -> new UserError("support-grant-not-found", "No such access."));
    }

    private SupportGrant grant(ResultSet rs, int n) throws SQLException {
        Instant ends = rs.getTimestamp("ends_at").toInstant();
        Instant revoked = ts(rs, "revoked_at");
        String state = revoked != null ? "REVOKED" : clock.instant().isBefore(ends) ? "ACTIVE" : "ENDED";
        return new SupportGrant(rs.getObject("id", UUID.class), rs.getString("reason"), SupportScope.valueOf(rs.getString("scope")),
            rs.getTimestamp("created_at").toInstant(), rs.getString("created_name"), ends, ts(rs, "claimed_at"), rs.getString("claimed_name"),
            revoked, ts(rs, "last_used_at"), state);
    }

    private static Instant ts(ResultSet rs, String col) throws SQLException { var t = rs.getTimestamp(col); return t == null ? null : t.toInstant(); }

    // ================================================================ the support engineer

    private record Held(UUID id, UUID tenantId, SupportScope scope, String reason, Instant endsAt) {}

    private void engineer(CurrentUser user) {
        Access.requirePlatform(user, Permission.OPS_MANAGE);
        // app.support_engineer only ever comes from the verified token of a platform-ops user
        jdbc.sql("SELECT set_config('app.support_engineer', ?, true)").param(user.userId()).query(String.class).single();
    }

    @Transactional
    public SupportSession claim(CurrentUser user, SupportClaim in) {
        engineer(user);
        String code = normal(in.code());
        if (code.length() != 12) throw new Refused("support-code-wrong", "That code is not right.");
        jdbc.sql("SELECT set_config('app.support_code', ?, true)").param(sha256(code)).query(String.class).single();
        var g = jdbc.sql("SELECT id, tenant_id, scope, reason, ends_at, revoked_at, claimed_by FROM support_grant WHERE code_hash = current_setting('app.support_code')")
            .query((rs, n) -> new Object[]{rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4),
                rs.getTimestamp(5).toInstant(), rs.getTimestamp(6), rs.getString(7)}).optional().orElse(null);
        jdbc.sql("SELECT set_config('app.support_code', '', true)").query(String.class).single();
        if (g == null) throw new Refused("support-code-wrong", "That code is not right.");
        if (g[5] != null || !clock.instant().isBefore((Instant) g[4])) throw new Refused("support-ended", "The hospital's approval has ended.");
        if (g[6] != null && !g[6].equals(user.userId())) throw new Refused("support-code-used", "Another engineer is already using this code.");
        UUID tenant = (UUID) g[1];
        TenantScope.apply(jdbc, tenant);
        if (g[6] == null)
            jdbc.sql("UPDATE support_grant SET claimed_at = ?, claimed_by = ?, claimed_name = ? WHERE id = ? AND claimed_by IS NULL")
                .params(Timestamp.from(clock.instant()), user.userId(), StaffNames.of(user), g[0]).update();
        audit.recordSupport(tenant, user.userId(), "support.session_started", "support_grant", (UUID) g[0], Map.of("grant", g[0].toString()));
        return new SupportSession((UUID) g[0], hospital(), (String) g[3], SupportScope.valueOf((String) g[2]), (Instant) g[4]);
    }

    /** The engineer's grants that are still open, across hospitals. */
    @Transactional
    public List<SupportSession> sessions(CurrentUser user) {
        engineer(user);
        var held = jdbc.sql("SELECT id, tenant_id, scope, reason, ends_at FROM support_grant WHERE claimed_by = current_setting('app.support_engineer') AND revoked_at IS NULL AND ends_at > ? ORDER BY ends_at")
            .param(Timestamp.from(clock.instant()))
            .query((rs, n) -> new Held(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), SupportScope.valueOf(rs.getString(3)), rs.getString(4),
                rs.getTimestamp(5).toInstant())).list();
        List<SupportSession> out = new ArrayList<>();
        for (Held h : held) { TenantScope.apply(jdbc, h.tenantId()); out.add(new SupportSession(h.id(), hospital(), h.reason(), h.scope(), h.endsAt())); }
        return out;
    }

    /** Checks the grant is this engineer's and still open, then works inside that hospital; logs the view there. */
    private Held enter(CurrentUser user, UUID grantId, String what, Map<String, Object> extra) {
        engineer(user);
        var h = jdbc.sql("SELECT id, tenant_id, scope, reason, ends_at, revoked_at FROM support_grant WHERE id = ? AND claimed_by = current_setting('app.support_engineer')")
            .param(grantId).query((rs, n) -> new Object[]{new Held(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                SupportScope.valueOf(rs.getString(3)), rs.getString(4), rs.getTimestamp(5).toInstant()), rs.getTimestamp(6)}).optional().orElse(null);
        if (h == null) throw new Refused("support-not-yours", "You have no access to this hospital. Ask the owner for a code.");
        Held held = (Held) h[0];
        if (h[1] != null || !clock.instant().isBefore(held.endsAt())) throw new Refused("support-ended", "The hospital's approval has ended.");
        if ("patients".equals(what) && held.scope() != SupportScope.PATIENTS)
            throw new Refused("support-scope", "The owner did not allow patient lookup for this access.");
        TenantScope.apply(jdbc, held.tenantId());
        jdbc.sql("UPDATE support_grant SET last_used_at = ? WHERE id = ?").params(Timestamp.from(clock.instant()), held.id()).update();
        Map<String, Object> details = new LinkedHashMap<>(extra);
        details.put("grant", held.id().toString());
        audit.recordSupport(held.tenantId(), user.userId(), "support.viewed_" + what, "support_grant", held.id(), details);
        return held;
    }

    private String hospital() { return jdbc.sql("SELECT name FROM tenant WHERE id = current_tenant()").query(String.class).optional().orElse(""); }
    private long count(String sql, Object... params) { return jdbc.sql(sql).params(params).query(Long.class).single(); }
    private List<SupportCount> counts(String sql, Object... params) {
        return jdbc.sql(sql).params(params).query((rs, n) -> new SupportCount(rs.getString(1), rs.getLong(2))).list();
    }

    @Transactional
    public SupportOverview overview(CurrentUser user, UUID grantId) {
        enter(user, grantId, "overview", Map.of());
        LocalDate today = new IstClock(clock).today();
        Timestamp weekAgo = Timestamp.from(clock.instant().minus(Duration.ofDays(7)));
        Map<String, String> settings = new LinkedHashMap<>();
        settings.put("messagesWithoutApp", jdbc.sql("SELECT fallback FROM notification_setting").query(String.class).optional().orElse("NONE"));
        settings.put("registeredDevicesRequired", String.valueOf(jdbc.sql("SELECT required FROM device_setting").query(Boolean.class).optional().orElse(false)));
        settings.put("privacyOfficerSet", String.valueOf(count("SELECT count(*) FROM privacy_setting") > 0));
        settings.put("privacyNoticeVersion", String.valueOf(jdbc.sql("SELECT max(version) FROM privacy_notice").query(Integer.class).optional().orElse(0)));
        settings.put("bookingLinksLive", String.valueOf(count("SELECT count(*) FROM booking_link WHERE revoked_at IS NULL")));
        settings.put("waitingRoomDisplaysLive", String.valueOf(count("SELECT count(*) FROM queue_display WHERE revoked_at IS NULL")));
        return new SupportOverview(hospital(), jdbc.sql("SELECT name FROM facility ORDER BY name").query(String.class).list(),
            count("SELECT count(*) FROM patient"),
            counts("SELECT status, count(*) FROM device GROUP BY status ORDER BY status"),
            count("SELECT count(*) FROM queue_token WHERE session_date = ?", today),
            count("SELECT count(*) FROM appointment WHERE session_date BETWEEN ? AND ? AND status <> 'CANCELLED'", today, today.plusDays(6)),
            count("SELECT count(*) FROM bill WHERE created_at > ?", weekAgo),
            counts("""
                SELECT c.series || ' (' || c.prefix || ')', coalesce(max(s.last_value), 0) FROM number_series_config c
                LEFT JOIN number_series s ON s.facility_id = c.facility_id AND s.series = c.series GROUP BY c.series, c.prefix ORDER BY 1"""),
            settings);
    }

    @Transactional
    public SupportMessages messages(CurrentUser user, UUID grantId) {
        enter(user, grantId, "messages", Map.of());
        Timestamp weekAgo = Timestamp.from(clock.instant().minus(Duration.ofDays(7)));
        var byStatus = counts("SELECT status, count(*) FROM notification_message WHERE created_at > ? GROUP BY status ORDER BY status", weekAgo);
        var failures = jdbc.sql("""
                SELECT created_at, template_code, status, channel, error, phone FROM notification_message
                WHERE created_at > ? AND status IN ('failed', 'undeliverable') ORDER BY created_at DESC LIMIT 30""").param(weekAgo)
            .query((rs, n) -> new SupportFailedMessage(rs.getTimestamp(1).toInstant(), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                "…" + rs.getString(6).substring(rs.getString(6).length() - 4))).list();
        return new SupportMessages(byStatus, failures);
    }

    /** The hospital's recent activity: what happened and by which role, never who or the details. */
    @Transactional
    public List<SupportAuditLine> activity(CurrentUser user, UUID grantId) {
        enter(user, grantId, "activity", Map.of());
        return jdbc.sql("SELECT occurred_at, action, entity_type, actor_roles FROM audit_event WHERE occurred_at > ? ORDER BY occurred_at DESC LIMIT 100")
            .param(Timestamp.from(clock.instant().minus(Duration.ofDays(2))))
            .query((rs, n) -> new SupportAuditLine(rs.getTimestamp(1).toInstant(), rs.getString(2), rs.getString(3),
                Arrays.asList((String[]) rs.getArray(4).getArray()))).list();
    }

    /** PATIENTS scope only: a patient by number or name (at most 20), demographics only, each lookup logged with its words. */
    @Transactional
    public List<SupportPatient> patients(CurrentUser user, UUID grantId, String q) {
        String query = q == null ? "" : q.strip();
        if (query.length() < 3) throw new UserError("support-query", "Type at least 3 letters or digits of the number or name.");
        enter(user, grantId, "patients", Map.of("query", query));
        LocalDate today = new IstClock(clock).today();
        return jdbc.sql("""
                SELECT id, mrn, full_name, sex, birth_date, preferred_language, phone IS NOT NULL, merged_into IS NOT NULL, created_at FROM patient
                WHERE mrn ILIKE :q OR full_name ILIKE :q ORDER BY created_at DESC LIMIT 20""")
            .param("q", "%" + query.replace("%", "").replace("_", "") + "%")
            .query((rs, n) -> {
                var birth = rs.getObject(5, LocalDate.class);
                return new SupportPatient(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4),
                    birth == null ? null : java.time.Period.between(birth, today).getYears(), rs.getString(6), rs.getBoolean(7), rs.getBoolean(8),
                    rs.getTimestamp(9).toInstant());
            }).list();
    }
}
