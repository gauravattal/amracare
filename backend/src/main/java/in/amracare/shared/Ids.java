package in.amracare.shared;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.UUID;

/**
 * UUIDv7 ids (RFC 9562): time-ordered, so new rows land at the end of the index. Ids made in the same millisecond by
 * this process keep their order (the 12-bit counter of RFC 9562 method 1, started at a random value below 2048 each
 * millisecond), so "ORDER BY at, id" is the order rows were written even when the clock does not move.
 */
public final class Ids {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static long lastMs = -1;
    private static int counter;
    private Ids() {}

    public static UUID newId() { return newId(Clock.systemUTC()); }

    static UUID newId(Clock clock) {
        long ms;
        int seq;
        byte[] r = new byte[10];
        RANDOM.nextBytes(r);
        synchronized (Ids.class) {
            ms = clock.millis();
            if (ms < lastMs && lastMs - ms < 1000) ms = lastMs;   // a tiny step back (or borrowed milliseconds): stay in order
            if (ms == lastMs && counter < 0xFFF) seq = ++counter;
            else {
                if (ms == lastMs) ms++;   // 4,096 ids in one millisecond: borrow the next one
                seq = counter = ((r[0] & 0x07) << 8) | (r[1] & 0xFF);
                lastMs = ms;
            }
        }
        long hi = (ms << 16) | 0x7000L | seq;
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
