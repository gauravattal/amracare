package in.amracare.opd;

import in.amracare.audit.AuditLog;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.opd.DisplayDtos.*;
import in.amracare.shared.Ids;
import in.amracare.shared.IstClock;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.regex.Pattern;

/**
 * DEV-028 waiting-room displays (handbook 9k). Admins and owners (SETTINGS_MANAGE at the working branch) create a
 * display: a secret link a TV opens without signing in. The board shows, for the branch's sessions running now (and
 * from an hour before they start), the token with the doctor and the next ones: numbers only, never names. Links are
 * 256-bit random codes; only their SHA-256 is stored, and a revoked link stops at once.
 */
@Service
public class Displays {
    private static final Pattern CODE = Pattern.compile("^[A-Za-z0-9_-]{43}$");
    private static final SecureRandom RANDOM = new SecureRandom();
    static final Duration BEFORE_START = Duration.ofHours(1);
    static final Duration AFTER_END = Duration.ofHours(1);

    private final JdbcClient jdbc;
    private final Schedules schedules;
    private final TokenQueue queue;
    private final AuditLog audit;
    private final Clock clock;

    Displays(JdbcClient jdbc, Schedules schedules, TokenQueue queue, AuditLog audit, Clock clock) {
        this.jdbc = jdbc; this.schedules = schedules; this.queue = queue; this.audit = audit; this.clock = clock;
    }

    // ---------------------------------------------------------------- managing

    @Transactional
    public List<Display> list(CurrentUser user) {
        TenantScope.apply(jdbc, user.tenantId());
        return jdbc.sql(SELECT + " ORDER BY d.revoked_at NULLS FIRST, d.created_at DESC").query((rs, n) -> display(rs)).list().stream()
            .filter(d -> Access.can(user, Permission.SETTINGS_MANAGE, d.facilityId())).toList();
    }

    @Transactional
    public DisplayCreated create(CurrentUser user, UUID branch, NewDisplay in) {
        Access.require(user, Permission.SETTINGS_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        byte[] secret = new byte[32];
        RANDOM.nextBytes(secret);
        String code = Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
        UUID id = Ids.newId();
        jdbc.sql("""
            INSERT INTO queue_display (id, tenant_id, facility_id, name, language, announce, code_hash, created_by)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)""")
            .params(id, user.tenantId(), branch, in.name().strip(), in.language().name(), !Boolean.FALSE.equals(in.announce()),
                sha256(code), user.userId()).update();
        audit.record("display.created", "queue_display", id, branch, Map.of("name", in.name().strip(), "language", in.language().name()));
        return new DisplayCreated(get(id), code);
    }

    @Transactional
    public Display revoke(CurrentUser user, UUID id) {
        TenantScope.apply(jdbc, user.tenantId());
        Display d = jdbc.sql(SELECT + " WHERE d.id = ?").param(id).query((rs, n) -> display(rs)).optional()
            .orElseThrow(() -> new UserError("display-not-found", "That display was not found."));
        Access.require(user, Permission.SETTINGS_MANAGE, d.facilityId());
        if (d.revokedAt() != null) return d;
        jdbc.sql("UPDATE queue_display SET revoked_at = ?, revoked_by = ? WHERE id = ?")
            .params(Timestamp.from(clock.instant()), user.userId(), id).update();
        audit.record("display.revoked", "queue_display", id, d.facilityId(), Map.of("name", d.name()));
        return get(id);
    }

    // ---------------------------------------------------------------- the board (no sign-in)

    /** 404 for a malformed, unknown or revoked code: a guess learns nothing. */
    @Transactional
    public Board board(String code) {
        if (code == null || !CODE.matcher(code).matches()) throw notFound();
        String hash = sha256(code);
        jdbc.sql("SELECT set_config('app.display_code', ?, true)").param(hash).query(String.class).single();
        record Found(UUID id, UUID tenantId, UUID facilityId, String language, boolean announce, Instant lastSeen) {}
        Found f = jdbc.sql("SELECT * FROM queue_display WHERE code_hash = ? AND revoked_at IS NULL").param(hash)
            .query((rs, n) -> new Found(rs.getObject("id", UUID.class), rs.getObject("tenant_id", UUID.class),
                rs.getObject("facility_id", UUID.class), rs.getString("language"), rs.getBoolean("announce"),
                rs.getTimestamp("last_seen_at") == null ? null : rs.getTimestamp("last_seen_at").toInstant()))
            .optional().orElseThrow(Displays::notFound);
        TenantScope.apply(jdbc, f.tenantId());
        Instant nowInstant = clock.instant();
        if (f.lastSeen() == null || f.lastSeen().isBefore(nowInstant.minusSeconds(60)))
            jdbc.sql("UPDATE queue_display SET last_seen_at = ? WHERE id = ?").params(Timestamp.from(nowInstant), f.id()).update();
        String hospital = jdbc.sql("SELECT name FROM tenant WHERE id = ?").param(f.tenantId()).query(String.class).single();
        String branch = jdbc.sql("SELECT name FROM facility WHERE id = ?").param(f.facilityId()).query(String.class).single();
        LocalDateTime now = new IstClock(clock).now();
        List<BoardLine> lines = new ArrayList<>();
        for (var s : schedules.sessionsInScope(f.tenantId(), Set.of(f.facilityId()), null, now.toLocalDate().minusDays(1), 2)) {
            if (now.isBefore(s.start().minus(BEFORE_START)) || !now.isBefore(s.end().plus(AFTER_END))) continue;
            if (s.status() != SessionCalendar.Status.OPEN) continue;
            BoardLine line = queue.boardLine(f.tenantId(), s, now);
            if (line != null) lines.add(line);
        }
        lines.sort(Comparator.comparing(BoardLine::start).thenComparing(BoardLine::doctorName));
        return new Board(hospital, branch, DisplayLanguage.valueOf(f.language()), f.announce(), now, lines);
    }

    // ---------------------------------------------------------------- helpers

    private static ResponseStatusException notFound() { return new ResponseStatusException(HttpStatus.NOT_FOUND); }

    static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static final String SELECT = "SELECT d.*, f.name AS facility_name FROM queue_display d JOIN facility f ON f.id = d.facility_id";

    private Display get(UUID id) {
        return jdbc.sql(SELECT + " WHERE d.id = ?").param(id).query((rs, n) -> display(rs)).single();
    }

    private static Display display(ResultSet rs) throws SQLException {
        return new Display(rs.getObject("id", UUID.class), rs.getObject("facility_id", UUID.class), rs.getString("facility_name"),
            rs.getString("name"), DisplayLanguage.valueOf(rs.getString("language")), rs.getBoolean("announce"),
            rs.getTimestamp("created_at").toInstant(), rs.getString("created_by"),
            rs.getTimestamp("revoked_at") == null ? null : rs.getTimestamp("revoked_at").toInstant(),
            rs.getTimestamp("last_seen_at") == null ? null : rs.getTimestamp("last_seen_at").toInstant());
    }
}
