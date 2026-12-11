package in.amracare.shared;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.UUID;

/** UUIDv7 ids (RFC 9562): time-ordered, so new rows land at the end of the index. */
public final class Ids {
    private static final SecureRandom RANDOM = new SecureRandom();
    private Ids() {}

    public static UUID newId() { return newId(Clock.systemUTC()); }

    static UUID newId(Clock clock) {
        long ms = clock.millis();
        byte[] r = new byte[10];
        RANDOM.nextBytes(r);
        long hi = (ms << 16) | 0x7000L | ((r[0] & 0x0FL) << 8) | (r[1] & 0xFFL);
        long lo = 0x8000000000000000L | ((r[2] & 0x3FL) << 56);
        for (int i = 3; i < 10; i++) lo |= (r[i] & 0xFFL) << (8 * (9 - i));
        return new UUID(hi, lo);
    }

    /** Milliseconds since the epoch written into a UUIDv7. */
    public static long timestampOf(UUID id) {
        if (id.version() != 7) throw new IllegalArgumentException("not a UUIDv7: " + id);
        return id.getMostSignificantBits() >>> 16;
    }
}
