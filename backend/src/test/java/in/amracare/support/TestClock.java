package in.amracare.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import java.time.*;

/**
 * A clock tests can set and move (DEV-026: waitlist offers run out after minutes, check-in grace). Import it with
 * the test's other configuration; it replaces the application's Clock bean.
 */
@TestConfiguration
public class TestClock {
    public static final class Settable extends Clock {
        private volatile Instant now = Instant.now();
        public void set(Instant i) { now = i; }
        public void setIst(LocalDateTime t) { now = t.atZone(ZoneId.of("Asia/Kolkata")).toInstant(); }
        public void advance(Duration d) { now = now.plus(d); }
        public void reset() { now = Instant.now(); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) {
            Settable self = this;
            return new Clock() {
                @Override public ZoneId getZone() { return zone; }
                @Override public Clock withZone(ZoneId z) { return self.withZone(z); }
                @Override public Instant instant() { return self.instant(); }
            };
        }
        @Override public Instant instant() { return now; }
    }

    @Bean @Primary
    public Settable settableClock() { return new Settable(); }
}
