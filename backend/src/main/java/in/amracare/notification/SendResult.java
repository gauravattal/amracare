package in.amracare.notification;

/**
 * What a gateway answers. A temporary problem (network, provider down, rate limit) is not a result:
 * the gateway throws, and the outbox retries the delivery later.
 */
sealed interface SendResult {
    /** Accepted by the provider; delivery status arrives later by webhook. */
    record Accepted(String providerId) implements SendResult {}
    /** This channel cannot carry it (not on WhatsApp, template not approved); try the next channel. */
    record NotDeliverable(String reason) implements SendResult {}
    /** The provider refused it for good (e.g. invalid number); do not try other channels. */
    record Rejected(String reason) implements SendResult {}
}
