package in.amracare.opd;

import in.amracare.tenancy.TenantScope;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

/**
 * DEV-047 (handbook 9ad): the secret link in a token message. 16 random bytes (22 characters: short enough for an
 * SMS, 128 bits); only the SHA-256 is stored. Valid until the end of the day after the token's session. Opening it
 * sets app.link_code to the hash (policy token_link_by_code lets exactly that row be read), then works as that hospital.
 */
@Component
class TokenLinks {
    private static final SecureRandom RANDOM = new SecureRandom();
    static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private final JdbcClient jdbc;
    private final Clock clock;
    private final String publicUrl;

    TokenLinks(JdbcClient jdbc, Clock clock, @Value("${amracare.links.public-url:http://localhost:5173}") String publicUrl) {
        this.jdbc = jdbc; this.clock = clock; this.publicUrl = publicUrl.replaceAll("/+$", "");
    }

    static String newCode(int bytes) {
        byte[] b = new byte[bytes];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    static String sha256(String s) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    String base() { return publicUrl; }

    /** Makes the link for a token in the current transaction; returns the full URL for the message. */
    String create(UUID tenantId, UUID tokenId, LocalDate sessionDate) {
        TenantScope.apply(jdbc, tenantId);
        String code = newCode(16);
        var now = clock.instant();
        var expires = sessionDate.plusDays(2).atStartOfDay(IST).toInstant();
        jdbc.sql("INSERT INTO token_link (id, tenant_id, token_id, code_hash, created_at, expires_at) VALUES (?, ?, ?, ?, ?, ?)")
            .params(UUID.randomUUID(), tenantId, tokenId, sha256(code), Timestamp.from(now), Timestamp.from(expires)).update();
        return publicUrl + "/api/t/" + code;
    }

    record Found(UUID linkId, UUID tenantId, UUID tokenId) {}

    /** The link's token, if the code is well formed, known and not expired; then the hospital's scope is applied. */
    Optional<Found> open(String code) {
        if (code == null || !code.matches("[A-Za-z0-9_-]{22}")) return Optional.empty();
        jdbc.sql("SELECT set_config('app.link_code', ?, true)").param(sha256(code)).query(String.class).single();
        var f = jdbc.sql("SELECT id, tenant_id, token_id FROM token_link WHERE code_hash = current_setting('app.link_code') AND expires_at > ?")
            .param(Timestamp.from(clock.instant()))
            .query((rs, n) -> new Found(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class))).optional();
        jdbc.sql("SELECT set_config('app.link_code', '', true)").query(String.class).single();
        f.ifPresent(x -> {
            TenantScope.apply(jdbc, x.tenantId());
            jdbc.sql("UPDATE token_link SET last_seen_at = ? WHERE id = ? AND (last_seen_at IS NULL OR last_seen_at < ?)")
                .params(Timestamp.from(clock.instant()), x.linkId(), Timestamp.from(clock.instant().minusSeconds(60))).update();
        });
        return f;
    }
}
