package in.amracare.billing;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * DEV-041 Cashfree Payment Gateway (chosen 20-12-2026; handbook 9x). Creates an order, asks for a UPI QR for its
 * payment session, reads an order's payments for the status check, and verifies webhooks
 * (Base64 HMAC-SHA256 of timestamp + raw body with the secret key). Test mode uses https://sandbox.cashfree.com/pg.
 */
@Component
@ConditionalOnProperty(name = "amracare.payments.provider", havingValue = "cashfree")
class CashfreeGateway implements PaymentGateway {
    private final RestClient http;
    private final PaymentProperties props;

    CashfreeGateway(RestClient.Builder builder, PaymentProperties props) {
        this.props = props;
        var c = props.cashfree();
        if (c == null || blank(c.appId()) || blank(c.secretKey()) || blank(c.baseUrl()))
            throw new IllegalStateException("amracare.payments.cashfree.base-url, app-id and secret-key are needed when the provider is cashfree");
        this.http = builder.baseUrl(c.baseUrl())
            .defaultHeader("x-client-id", c.appId())
            .defaultHeader("x-client-secret", c.secretKey())
            .defaultHeader("x-api-version", blank(c.apiVersion()) ? "2025-01-01" : c.apiVersion())
            .build();
    }

    @Override public String name() { return "cashfree"; }

    @Override
    public UpiOrder createUpiOrder(String orderId, long paise, String customerId, String phone, String name) {
        Map<String, Object> customer = new LinkedHashMap<>();
        customer.put("customer_id", customerId);
        customer.put("customer_phone", phone == null || phone.isBlank() ? "9999999999" : phone.replace("+91", ""));
        if (name != null) customer.put("customer_name", name);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("order_id", orderId);
        body.put("order_amount", BigDecimal.valueOf(paise, 2));
        body.put("order_currency", "INR");
        body.put("customer_details", customer);
        if (!blank(props.notifyUrl())) body.put("order_meta", Map.of("notify_url", props.notifyUrl()));
        body.put("order_expiry_time", java.time.OffsetDateTime.now(java.time.ZoneOffset.ofHoursMinutes(5, 30)).plusMinutes(20).withNano(0).toString());
        JsonNode order = http.post().uri("/orders").contentType(MediaType.APPLICATION_JSON).body(body).retrieve().body(JsonNode.class);
        String session = order.path("payment_session_id").asString();
        JsonNode pay = http.post().uri("/orders/sessions").contentType(MediaType.APPLICATION_JSON)
            .body(Map.of("payment_session_id", session, "payment_method", Map.of("upi", Map.of("channel", "qrcode"))))
            .retrieve().body(JsonNode.class);
        JsonNode payload = pay.path("data").path("payload");
        String qr = payload.path("qrcode").asString(null);
        String link = payload.path("default").asString(null);   // a upi:// link when Cashfree gives one; the QR is what the counter shows
        return new UpiOrder(orderId, qr, link);
    }

    @Override
    public Status status(String orderId) {
        JsonNode payments;
        try {
            payments = http.get().uri("/orders/{id}/payments", orderId).retrieve().body(JsonNode.class);
        } catch (HttpClientErrorException.NotFound e) {
            return new Status(State.PENDING, null, 0, null);
        }
        if (payments != null) for (JsonNode p : payments)
            if (p.path("payment_status").asString("").equals("SUCCESS"))
                return new Status(State.PAID, p.path("cf_payment_id").asString(), Payments.amountPaise(p.path("payment_amount")), null);
        // a failed attempt does not end the order (the patient may try again); only an expired or ended order does
        JsonNode order = http.get().uri("/orders/{id}", orderId).retrieve().body(JsonNode.class);
        String st = order == null ? "" : order.path("order_status").asString("");
        return st.equals("EXPIRED") || st.equals("TERMINATED")
            ? new Status(State.FAILED, null, 0, st.toLowerCase(java.util.Locale.ROOT)) : new Status(State.PENDING, null, 0, null);
    }

    @Override
    public void cancel(String orderId) {
        try {
            http.patch().uri("/orders/{id}", orderId).contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .body(java.util.Map.of("order_status", "TERMINATED")).retrieve().toBodilessEntity();
        } catch (RuntimeException e) {
            org.slf4j.LoggerFactory.getLogger(CashfreeGateway.class).warn("could not end order {} at Cashfree: {}", orderId, e.toString());
        }
    }

    @Override
    public boolean verify(String timestamp, String rawBody, String signature) {
        if (timestamp == null || signature == null) return false;
        String expected = FakePaymentGateway.sign(timestamp, rawBody, props.cashfree().secretKey());
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), signature.getBytes(StandardCharsets.UTF_8));
    }

    private static boolean blank(String s) { return s == null || s.isBlank(); }
}
