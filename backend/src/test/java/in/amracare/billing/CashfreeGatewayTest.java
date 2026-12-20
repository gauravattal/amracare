package in.amracare.billing;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

/** DEV-041: what we send to Cashfree and how its answers are read, against a recorded pretend Cashfree (no network). */
class CashfreeGatewayTest {
    MockRestServiceServer server;
    CashfreeGateway gw;

    @BeforeEach void setUp() {
        var builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        gw = new CashfreeGateway(builder, new PaymentProperties("cashfree",
            new PaymentProperties.Cashfree("https://sandbox.cashfree.com/pg", "TEST-APP", "TEST-SECRET", null), "https://amracare.example/api/webhooks/payments", Duration.ofMinutes(1)));
    }

    @Test void createsAnOrderAndAsksForAUpiQr() {
        server.expect(requestTo("https://sandbox.cashfree.com/pg/orders")).andExpect(method(HttpMethod.POST))
            .andExpect(header("x-client-id", "TEST-APP")).andExpect(header("x-client-secret", "TEST-SECRET")).andExpect(header("x-api-version", "2025-01-01"))
            .andExpect(jsonPath("$.order_id").value("AC123")).andExpect(jsonPath("$.order_amount").value(370.00)).andExpect(jsonPath("$.order_currency").value("INR"))
            .andExpect(jsonPath("$.customer_details.customer_phone").value("9806012345"))
            .andExpect(jsonPath("$.order_meta.notify_url").value("https://amracare.example/api/webhooks/payments"))
            .andRespond(withSuccess("{\"order_id\":\"AC123\",\"payment_session_id\":\"session_abc\",\"order_status\":\"ACTIVE\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://sandbox.cashfree.com/pg/orders/sessions")).andExpect(method(HttpMethod.POST))
            .andExpect(jsonPath("$.payment_session_id").value("session_abc")).andExpect(jsonPath("$.payment_method.upi.channel").value("qrcode"))
            .andRespond(withSuccess("{\"channel\":\"link\",\"action\":\"custom\",\"data\":{\"payload\":{\"qrcode\":\"data:image/png;base64,iVBOR\"}}}", MediaType.APPLICATION_JSON));
        var o = gw.createUpiOrder("AC123", 37000, "p1", "+919806012345", "Asha Patil");
        assertThat(o.qrImage()).startsWith("data:image/png");
        server.verify();
    }

    @Test void aSuccessfulPaymentMeansPaidAndAFailedAttemptKeepsTheOrderOpen() {
        server.expect(requestTo("https://sandbox.cashfree.com/pg/orders/AC1/payments"))
            .andRespond(withSuccess("[{\"cf_payment_id\":\"111\",\"payment_status\":\"FAILED\",\"payment_amount\":370},{\"cf_payment_id\":\"112\",\"payment_status\":\"SUCCESS\",\"payment_amount\":370.00}]", MediaType.APPLICATION_JSON));
        var st = gw.status("AC1");
        assertThat(st.state()).isEqualTo(PaymentGateway.State.PAID);
        assertThat(st.gatewayPaymentId()).isEqualTo("112");
        assertThat(st.paidPaise()).isEqualTo(37000);

        server.reset();
        server.expect(requestTo("https://sandbox.cashfree.com/pg/orders/AC2/payments"))
            .andRespond(withSuccess("[{\"cf_payment_id\":\"113\",\"payment_status\":\"FAILED\",\"payment_amount\":370}]", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://sandbox.cashfree.com/pg/orders/AC2")).andRespond(withSuccess("{\"order_status\":\"ACTIVE\"}", MediaType.APPLICATION_JSON));
        assertThat(gw.status("AC2").state()).isEqualTo(PaymentGateway.State.PENDING);

        server.reset();
        server.expect(requestTo("https://sandbox.cashfree.com/pg/orders/AC3/payments")).andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://sandbox.cashfree.com/pg/orders/AC3")).andRespond(withSuccess("{\"order_status\":\"EXPIRED\"}", MediaType.APPLICATION_JSON));
        assertThat(gw.status("AC3").state()).isEqualTo(PaymentGateway.State.FAILED);

        server.reset();
        server.expect(requestTo("https://sandbox.cashfree.com/pg/orders/AC4/payments")).andRespond(withStatus(HttpStatus.NOT_FOUND));
        assertThat(gw.status("AC4").state()).isEqualTo(PaymentGateway.State.PENDING);   // EC-38: never failed by not knowing
    }

    @Test void cancellingIsBestEffortAndWebhooksMustBeSignedWithTheSecret() {
        server.expect(requestTo("https://sandbox.cashfree.com/pg/orders/AC5")).andExpect(method(HttpMethod.PATCH))
            .andExpect(jsonPath("$.order_status").value("TERMINATED")).andRespond(withServerError());
        gw.cancel("AC5");   // no exception
        String body = "{\"data\":{\"order\":{\"order_id\":\"AC5\"}}}";
        assertThat(gw.verify("1773120900", body, FakePaymentGateway.sign("1773120900", body, "TEST-SECRET"))).isTrue();
        assertThat(gw.verify("1773120900", body, FakePaymentGateway.sign("1773120900", body, FakePaymentGateway.SECRET))).isFalse();
        assertThat(gw.verify("1773120901", body, FakePaymentGateway.sign("1773120900", body, "TEST-SECRET"))).isFalse();
        assertThat(gw.verify(null, body, "x")).isFalse();
    }
}
