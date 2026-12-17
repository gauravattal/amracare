package in.amracare.opd;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/** The clock appointments and offers run on (tests replace it to move time), and amracare.opd.* settings. */
@Configuration
@EnableConfigurationProperties(OpdProperties.class)
class OpdConfig {
    @Bean
    @ConditionalOnMissingBean
    Clock clock() { return Clock.systemUTC(); }
}
