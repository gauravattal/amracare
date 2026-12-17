package in.amracare.api;

import in.amracare.identity.CurrentUser;
import in.amracare.identity.CurrentUserProvider;
import in.amracare.tenancy.TenantScope;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Replays the kept response when a saving request (POST, PUT, PATCH, DELETE) is repeated with the same
 * Idempotency-Key. Runs after Spring Security (default filter order), because keys belong to a signed-in user.
 *
 *   first request with a key            → row 'in_progress', request runs, response kept, row 'completed'
 *   same key, same body, completed      → kept status and body sent again, header Idempotent-Replayed: true
 *   same key, same body, still running  → 409 request-in-progress, Retry-After: 1
 *   same key, different body            → 422 idempotency-key-reused
 *   first try ended in a 5xx            → row 'failed'; the next try with the key runs again
 *   key malformed                       → 400 bad-idempotency-key (8-128 of A-Z a-z 0-9 _ -)
 * A row stuck 'in_progress' for over 2 minutes (server stopped mid-request) may be taken over by a retry.
 * Keys are per hospital and per user, so two users can never collide.
 */
@Component
public class IdempotencyFilter extends OncePerRequestFilter {
    public static final String HEADER = "Idempotency-Key";
    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9_-]{8,128}");
    private static final Set<String> SAVING = Set.of("POST", "PUT", "PATCH", "DELETE");
    private static final int MAX_BODY = 1024 * 1024;

    private final JdbcClient jdbc;
    private final TransactionTemplate own;
    private final CurrentUserProvider users;

    public IdempotencyFilter(JdbcClient jdbc, PlatformTransactionManager txm, CurrentUserProvider users) {
        this.jdbc = jdbc;
        this.users = users;
        this.own = new TransactionTemplate(txm);
        this.own.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest req) {
        // Patient-app endpoints (/api/patient/**) have no hospital to keep keys under and are safe to repeat by design
        // (DEV-026A), so a key sent there is ignored rather than failing on a patient token.
        return req.getHeader(HEADER) == null || !SAVING.contains(req.getMethod()) || req.getRequestURI().startsWith("/api/patient/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        String key = req.getHeader(HEADER);
        if (!KEY.matcher(key).matches()) {
            Problems.write(res, 400, "bad-idempotency-key", "Bad request", "The Idempotency-Key header must be 8 to 128 letters, digits, _ or -.");
            return;
        }
        Optional<CurrentUser> who = users.current();
        if (who.isEmpty()) { chain.doFilter(req, res); return; }   // unauthenticated: security already answered
        CurrentUser u = who.get();

        byte[] body = req.getInputStream().readNBytes(MAX_BODY + 1);
        if (body.length > MAX_BODY) {
            Problems.write(res, 413, "too-large", "Too large", "The request is larger than 1 MB.");
            return;
        }
        String path = req.getRequestURI();
        String hash = sha256(req.getMethod() + "\n" + path + "?" + Optional.ofNullable(req.getQueryString()).orElse(""), body);

        Claim claim = own.execute(s -> claim(u, key, hash, req.getMethod(), path));
        switch (claim.outcome) {
            case REUSED -> { Problems.write(res, 422, "idempotency-key-reused", "Cannot do this",
                    "This Idempotency-Key was already used for a different request."); return; }
            case IN_PROGRESS -> { res.setHeader("Retry-After", "1"); Problems.write(res, 409, "request-in-progress", "Still saving",
                    "The same request is still being saved. Wait a moment and check again."); return; }
            case REPLAY -> {
                res.setStatus(claim.status);
                if (claim.type != null) res.setContentType(claim.type);
                res.setHeader("Idempotent-Replayed", "true");
                if (claim.body != null) res.getOutputStream().write(claim.body);
                return;
            }
            case RUN -> { }
        }

        var wrapped = new ContentCachingResponseWrapper(res);
        int status = 500;
        try {
            chain.doFilter(new CachedBody(req, body), wrapped);
            status = wrapped.getStatus();
        } finally {
            final int st = status;
            byte[] out = wrapped.getContentAsByteArray();
            own.executeWithoutResult(s -> {
                TenantScope.apply(jdbc, u.tenantId());
                jdbc.sql("""
                        UPDATE idempotency_key SET state = ?, response_status = ?, response_type = ?, response_body = ?, updated_at = now()
                        WHERE tenant_id = ? AND user_id = ? AND key = ?""")
                    .params(st >= 500 ? "failed" : "completed", st, wrapped.getContentType(), out, u.tenantId(), u.userId(), key)
                    .update();
            });
            wrapped.copyBodyToResponse();
        }
    }

    enum Outcome { RUN, REPLAY, IN_PROGRESS, REUSED }
    record Claim(Outcome outcome, int status, String type, byte[] body) {
        static Claim of(Outcome o) { return new Claim(o, 0, null, null); }
    }

    private Claim claim(CurrentUser u, String key, String hash, String method, String path) {
        TenantScope.apply(jdbc, u.tenantId());
        int inserted = jdbc.sql("""
                INSERT INTO idempotency_key (tenant_id, user_id, key, request_hash, method, path, state)
                VALUES (?, ?, ?, ?, ?, ?, 'in_progress') ON CONFLICT DO NOTHING""")
            .params(u.tenantId(), u.userId(), key, hash, method, path).update();
        if (inserted == 1) return Claim.of(Outcome.RUN);

        Map<String, Object> row = jdbc.sql("""
                SELECT request_hash, state, response_status, response_type, response_body,
                       updated_at < now() - interval '2 minutes' AS stale
                FROM idempotency_key WHERE tenant_id = ? AND user_id = ? AND key = ? FOR UPDATE""")
            .params(u.tenantId(), u.userId(), key).query().singleRow();
        if (!hash.equals(row.get("request_hash"))) return Claim.of(Outcome.REUSED);
        String state = (String) row.get("state");
        boolean retry = "failed".equals(state) || ("in_progress".equals(state) && Boolean.TRUE.equals(row.get("stale")));
        if (retry) {
            jdbc.sql("UPDATE idempotency_key SET state = 'in_progress', updated_at = now() WHERE tenant_id = ? AND user_id = ? AND key = ?")
                .params(u.tenantId(), u.userId(), key).update();
            return Claim.of(Outcome.RUN);
        }
        if ("in_progress".equals(state)) return Claim.of(Outcome.IN_PROGRESS);
        return new Claim(Outcome.REPLAY, ((Number) row.get("response_status")).intValue(),
                (String) row.get("response_type"), (byte[]) row.get("response_body"));
    }

    static String sha256(String head, byte[] body) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update(head.getBytes(StandardCharsets.UTF_8));
            md.update((byte) 0);
            md.update(body);
            return HexFormat.of().formatHex(md.digest());
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    /** Lets the controller read the body again after the filter has read it for the hash. */
    static final class CachedBody extends HttpServletRequestWrapper {
        private final byte[] body;
        CachedBody(HttpServletRequest r, byte[] body) { super(r); this.body = body; }
        @Override public ServletInputStream getInputStream() {
            var in = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                public int read() { return in.read(); }
                public int read(byte[] b, int off, int len) { return in.read(b, off, len); }
                public boolean isFinished() { return in.available() == 0; }
                public boolean isReady() { return true; }
                public void setReadListener(ReadListener l) { throw new UnsupportedOperationException(); }
            };
        }
        @Override public BufferedReader getReader() {
            return new BufferedReader(new InputStreamReader(getInputStream(), StandardCharsets.UTF_8));
        }
        @Override public int getContentLength() { return body.length; }
        @Override public long getContentLengthLong() { return body.length; }
    }
}
