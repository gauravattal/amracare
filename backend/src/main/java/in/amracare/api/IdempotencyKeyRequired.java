package in.amracare.api;

/** Thrown when an @Idempotent endpoint is called without an Idempotency-Key header; becomes HTTP 400. */
public class IdempotencyKeyRequired extends RuntimeException {
    public IdempotencyKeyRequired() { super("Idempotency-Key header is required"); }
}
