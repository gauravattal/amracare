package in.amracare.billing;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * DEV-041 a pretend gateway for development, tests and demos (no money moves). Orders wait until {@link #pay} or
 * {@link #fail}; webhooks are signed like Cashfree's with the secret {@link #SECRET}.
 */
@Component
@ConditionalOnProperty(name = "amracare.payments.provider", havingValue = "fake", matchIfMissing = true)
public class FakePaymentGateway implements PaymentGateway {
    public static final String SECRET = "fake-gateway-secret";
    private final Map<String, Status> orders = new ConcurrentHashMap<>();
    private final Map<String, Long> amounts = new ConcurrentHashMap<>();

    @Override public String name() { return "fake"; }

    @Override
    public UpiOrder createUpiOrder(String orderId, long paise, String customerId, String phone, String name) {
        orders.putIfAbsent(orderId, new Status(State.PENDING, null, 0, null));
        amounts.put(orderId, paise);
        return new UpiOrder(orderId, null, "upi://pay?pa=amracare.test@fake&am=" + java.math.BigDecimal.valueOf(paise, 2).toPlainString() + "&tr=" + orderId);
    }

    @Override
    public Status status(String orderId) { return orders.getOrDefault(orderId, new Status(State.PENDING, null, 0, null)); }

    /** The patient pays (in tests and demos): the order becomes PAID with a new payment id. */
    public String pay(String orderId) {
        String paymentId = "FAKEPAY-" + orderId;
        orders.put(orderId, new Status(State.PAID, paymentId, amounts.getOrDefault(orderId, 0L), null));
        return paymentId;
    }

    public void fail(String orderId, String why) { orders.put(orderId, new Status(State.FAILED, null, 0, why)); }

    public long amount(String orderId) { return amounts.getOrDefault(orderId, 0L); }

    @Override
    public boolean verify(String timestamp, String rawBody, String signature) {
        return signature != null && MessageDigest.isEqual(sign(timestamp, rawBody, SECRET).getBytes(StandardCharsets.UTF_8), signature.getBytes(StandardCharsets.UTF_8));
    }

    /** Cashfree's webhook signature: Base64(HMAC-SHA256(timestamp + raw body, secret)). */
    static String sign(String timestamp, String rawBody, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return Base64.getEncoder().encodeToString(mac.doFinal((timestamp + rawBody).getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
