package in.amracare.notification;

import in.amracare.shared.Lang;
import in.amracare.shared.IndianMobile;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestClient;

import java.util.List;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

/** The Cloud API call and its answer mapping, against a stand-in server (no network). */
class MetaWhatsAppGatewayTest {
    MockRestServiceServer server;
    MetaWhatsAppGateway gateway;
    final IndianMobile to = IndianMobile.parse("9822041112").orElseThrow();

    @BeforeEach void setUp() {
        RestClient.Builder b = RestClient.builder();
        server = MockRestServiceServer.bindTo(b).build();
        var props = new NotificationProperties(new NotificationProperties.WhatsApp("meta",
            new NotificationProperties.Meta("v23.0", "12345", "tok", "secret", "vt", "https://graph.test")), null, null);
        gateway = new MetaWhatsAppGateway(b, props);
    }

    @Test void sendsTheTemplateAndReturnsTheMessageId() {
        server.expect(requestTo("https://graph.test/v23.0/12345/messages"))
            .andExpect(method(org.springframework.http.HttpMethod.POST))
            .andExpect(header("Authorization", "Bearer tok"))
            .andExpect(jsonPath("$.messaging_product").value("whatsapp"))
            .andExpect(jsonPath("$.to").value("919822041112"))
            .andExpect(jsonPath("$.template.name").value("amracare_token_issued"))
            .andExpect(jsonPath("$.template.language.code").value("mr"))
            .andExpect(jsonPath("$.template.components[0].parameters[1].text").value("11"))
            .andRespond(withSuccess("{\"messages\":[{\"id\":\"wamid.ABC\"}]}", MediaType.APPLICATION_JSON));
        var r = gateway.sendTemplate(to, "amracare_token_issued", Lang.MR, List.of("Sai Clinic", "11", "Dr. Deshmukh"));
        assertThat(r).isEqualTo(new SendResult.Accepted("wamid.ABC"));
        server.verify();
    }

    @Test void notOnWhatsAppMeansTryTheNextChannel() {
        server.expect(requestTo("https://graph.test/v23.0/12345/messages"))
            .andRespond(withBadRequest().contentType(MediaType.APPLICATION_JSON).body("{\"error\":{\"code\":131026,\"message\":\"undeliverable\"}}"));
        assertThat(gateway.sendTemplate(to, "x", Lang.EN, List.of())).isEqualTo(new SendResult.NotDeliverable("whatsapp-131026"));
    }

    @Test void templateProblemAlsoFallsBack() {
        server.expect(requestTo("https://graph.test/v23.0/12345/messages"))
            .andRespond(withBadRequest().contentType(MediaType.APPLICATION_JSON).body("{\"error\":{\"code\":132001}}"));
        assertThat(gateway.sendTemplate(to, "x", Lang.EN, List.of())).isInstanceOf(SendResult.NotDeliverable.class);
    }

    @Test void otherClientErrorsAreRejected() {
        server.expect(requestTo("https://graph.test/v23.0/12345/messages"))
            .andRespond(withBadRequest().contentType(MediaType.APPLICATION_JSON).body("{\"error\":{\"code\":100}}"));
        assertThat(gateway.sendTemplate(to, "x", Lang.EN, List.of())).isEqualTo(new SendResult.Rejected("whatsapp-100"));
    }

    @Test void rateLimitsAndServerErrorsThrowSoTheOutboxRetries() {
        server.expect(requestTo("https://graph.test/v23.0/12345/messages")).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));
        assertThatThrownBy(() -> gateway.sendTemplate(to, "x", Lang.EN, List.of())).isInstanceOf(HttpClientErrorException.class);
        server.reset();
        server.expect(requestTo("https://graph.test/v23.0/12345/messages")).andRespond(withServerError());
        assertThatThrownBy(() -> gateway.sendTemplate(to, "x", Lang.EN, List.of())).isInstanceOf(HttpServerErrorException.class);
    }

    @Test void webhookSignatures() {
        byte[] body = "{\"entry\":[]}".getBytes();
        String sig = WebhookSignature.sign("secret", body);
        assertThat(sig).startsWith("sha256=").hasSize(71);
        assertThat(WebhookSignature.valid("secret", body, sig)).isTrue();
        assertThat(WebhookSignature.valid("other", body, sig)).isFalse();
        assertThat(WebhookSignature.valid("secret", "{}".getBytes(), sig)).isFalse();
        assertThat(WebhookSignature.valid("secret", body, null)).isFalse();
    }
}
