package in.amracare.opd;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * amracare.opd.* (DEV-026). Hospital-level settings will move to tenant settings (DEV-020); these are the defaults.
 *   grace-minutes  EC-14: a booked patient arriving up to this many minutes after the slot keeps the slot's place (15)
 *   offer-minutes  EC-15: how long a waitlist offer holds a freed slot before it passes to the next patient (10)
 *   offer-sweep    how often OfferTimer looks for offers that ran out (30 s)
 */
@ConfigurationProperties("amracare.opd")
public record OpdProperties(Integer graceMinutes, Integer offerMinutes, Duration offerSweep) {
    public OpdProperties {
        if (graceMinutes == null) graceMinutes = 15;
        if (offerMinutes == null) offerMinutes = 10;
        if (offerSweep == null) offerSweep = Duration.ofSeconds(30);
    }
}
