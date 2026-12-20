package in.amracare.billing;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * amracare.payments.* (DEV-041, handbook 9x)
 *   provider          fake (default) or cashfree
 *   cashfree.base-url https://sandbox.cashfree.com/pg (test mode) or https://api.cashfree.com/pg (live)
 *   cashfree.app-id   the App ID (x-client-id); secret-key the Secret Key (x-client-secret, also signs webhooks)
 *   cashfree.api-version  x-api-version sent with every request
 *   notify-url        where the gateway sends webhooks: {public url}/api/webhooks/cashfree
 *   poll-after        how long a UPI payment waits before the status check starts asking the gateway
 */
@ConfigurationProperties("amracare.payments")
record PaymentProperties(String provider, Cashfree cashfree, String notifyUrl, java.time.Duration pollAfter) {
    record Cashfree(String baseUrl, String appId, String secretKey, String apiVersion) {}
}
