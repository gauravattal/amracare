package in.amracare.keycloak;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;

/**
 * One login code in flight. Kept in Keycloak's authentication session as notes (strings), never the code itself:
 * only a salted SHA-256 hash. Pure Java so it can be tested without Keycloak.
 *
 * Rules: 6 digits; valid 10 minutes; at most 5 wrong tries; at most 3 sends per login; 30 seconds between sends.
 */
record OtpChallenge(String hash, String salt, long expiresAt, int attempts, int sends, long lastSentAt) {
    static final int DIGITS = 6;
    static final long TTL_SECONDS = 600, RESEND_AFTER_SECONDS = 30;
    static final int MAX_ATTEMPTS = 5, MAX_SENDS = 3;
    private static final SecureRandom RANDOM = new SecureRandom();

    enum Check { OK, WRONG, EXPIRED, LOCKED }

    /** A new code; returns the code (to send) and the challenge (to keep). */
    static Map.Entry<String, OtpChallenge> issue(Instant now, int sendsSoFar) {
        String code = String.format("%06d", RANDOM.nextInt(1_000_000));
        byte[] s = new byte[16];
        RANDOM.nextBytes(s);
        String salt = HexFormat.of().formatHex(s);
        long t = now.getEpochSecond();
        return Map.entry(code, new OtpChallenge(hash(salt, code), salt, t + TTL_SECONDS, 0, sendsSoFar + 1, t));
    }

    Check check(String typed, Instant now) {
        if (attempts >= MAX_ATTEMPTS) return Check.LOCKED;
        if (now.getEpochSecond() > expiresAt) return Check.EXPIRED;
        String clean = typed == null ? "" : typed.replaceAll("\\s", "");
        boolean ok = clean.matches("\\d{" + DIGITS + "}")
            && MessageDigest.isEqual(hash(salt, clean).getBytes(StandardCharsets.UTF_8), hash.getBytes(StandardCharsets.UTF_8));
        return ok ? Check.OK : Check.WRONG;
    }

    OtpChallenge withFailedAttempt() { return new OtpChallenge(hash, salt, expiresAt, attempts + 1, sends, lastSentAt); }
    int attemptsLeft() { return Math.max(0, MAX_ATTEMPTS - attempts); }
    boolean canResend(Instant now) { return sends < MAX_SENDS && now.getEpochSecond() - lastSentAt >= RESEND_AFTER_SECONDS; }

    static String hash(String salt, String code) {
        try {
            var md = MessageDigest.getInstance("SHA-256");
            md.update(salt.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(md.digest(code.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    /** Stored as one note "hash|salt|expiresAt|attempts|sends|lastSentAt". */
    String toNote() { return String.join("|", hash, salt, Long.toString(expiresAt), Integer.toString(attempts), Integer.toString(sends), Long.toString(lastSentAt)); }

    static OtpChallenge fromNote(String note) {
        if (note == null) return null;
        String[] p = note.split("\\|");
        if (p.length != 6) return null;
        return new OtpChallenge(p[0], p[1], Long.parseLong(p[2]), Integer.parseInt(p[3]), Integer.parseInt(p[4]), Long.parseLong(p[5]));
    }
}
