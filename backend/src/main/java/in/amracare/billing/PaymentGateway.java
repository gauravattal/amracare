package in.amracare.billing;

/**
 * DEV-041 an online payment gateway (handbook 9x). The order id is ours (the payment's id); the gateway gives a payment
 * id once someone pays. Implementations: {@link FakePaymentGateway} (default, tests and demos) and {@link CashfreeGateway}.
 */
interface PaymentGateway {
    /** What the counter shows: a QR image (data: URL) when the gateway gives one, and the UPI link either way. */
    record UpiOrder(String gatewayOrderId, String qrImage, String upiLink) {}

    enum State { PENDING, PAID, FAILED }

    /** The order's state at the gateway; for PAID the gateway's payment id and the amount paid in paise. */
    record Status(State state, String gatewayPaymentId, long paidPaise, String failure) {}

    String name();

    UpiOrder createUpiOrder(String orderId, long paise, String customerId, String phone, String name);

    Status status(String orderId);

    /** Asks the gateway to end an order the counter stopped (best effort: a payment already in flight may still land). */
    default void cancel(String orderId) {}

    /** Checks a webhook's signature over its exact body. */
    boolean verify(String timestamp, String rawBody, String signature);
}
