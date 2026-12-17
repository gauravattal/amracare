package in.amracare.api;

import in.amracare.shared.IstClock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.validation.autoconfigure.ValidationConfigurationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * @Past / @PastOrPresent / @Future on request fields compare with today in India, not with the server's time zone
 * (UTC). Without this, between midnight and 05:30 IST "today" in India is still yesterday on the server, and a baby
 * born today could not be registered with today's date. Uses the application's Clock (tests move it).
 */
@Configuration
class IndiaDateValidation {
    @Bean
    ValidationConfigurationCustomizer indiaClockForValidation(ObjectProvider<Clock> clock) {
        return c -> c.clockProvider(() -> clock.getIfAvailable(Clock::systemUTC).withZone(IstClock.IST));
    }
}
