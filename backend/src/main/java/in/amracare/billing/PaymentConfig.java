package in.amracare.billing;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** DEV-041: binds amracare.payments.*. */
@Configuration
@EnableConfigurationProperties(PaymentProperties.class)
class PaymentConfig {}
