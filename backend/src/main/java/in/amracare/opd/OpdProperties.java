package in.amracare.opd;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * amracare.opd.* (DEV-026). Hospital-level settings will move to tenant settings (DEV-020); these are the defaults.
 *   grace-minutes  EC-14: a booked patient arriving up to this many minutes after the slot keeps the slot's place (15)
 *   offer-minutes  EC-15: how long a waitlist offer holds a freed slot before it passes to the next patient (10)
 *   offer-sweep    how often OfferTimer looks for offers that ran out (30 s)
 *   token-opens-before  DEV-027: tokens can be issued from this long before a session starts (3 h)
 *   turn-near-ahead     DEV-027: "your turn is near" goes when this many or fewer patients are ahead (2)
 *   recall-after        EC-13: a patient who missed their turn is put back after this many tokens (3)
 */
@ConfigurationProperties("amracare.opd")
public record OpdProperties(Integer graceMinutes, Integer offerMinutes, Duration offerSweep, Duration tokenOpensBefore,
                           Integer turnNearAhead, Integer recallAfter) {
    public OpdProperties {
        if (graceMinutes == null) graceMinutes = 15;
        if (offerMinutes == null) offerMinutes = 10;
        if (offerSweep == null) offerSweep = Duration.ofSeconds(30);
        if (tokenOpensBefore == null) tokenOpensBefore = Duration.ofHours(3);
        if (turnNearAhead == null) turnNearAhead = 2;
        if (recallAfter == null) recallAfter = 3;
    }
}
