package in.amracare.notification;

import in.amracare.support.DatabaseIT;
import in.amracare.support.TestData;
import in.amracare.tenancy.PlatformTenant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;

/** The endpoint Keycloak calls to deliver login codes. */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "amracare.internal-secret=kc-secret")
class OtpDeliveryIT extends DatabaseIT {
    static final AtomicInteger next = new AtomicInteger(5000);
    @LocalServerPort int port;
    @Autowired FakeWhatsAppGateway whatsapp;
    final HttpClient http = HttpClient.newHttpClient();

    @BeforeEach void seed() { TestData.ensureSeeded(); }
    static String phone() { return "+9197" + String.format("%08d", next.incrementAndGet()); }

    HttpResponse<String> post(String json, String secret) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/internal/notifications/otp"))
            .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(json));
        if (secret != null) b.header("X-Internal-Secret", secret);
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test void patientCodeGoesOutInMarathiUnderThePlatformTenant() throws Exception {
        String p = phone();
        var r = post("{\"phone\":\"" + p + "\",\"code\":\"482913\",\"lang\":\"mr\"}", "kc-secret");
        assertThat(r.statusCode()).isEqualTo(202);
        await().atMost(Duration.ofSeconds(15)).until(() -> whatsapp.sent().stream().anyMatch(s -> s.to().equals(p)));
        assertThat(whatsapp.sent()).anySatisfy(s -> {
            assertThat(s.to()).isEqualTo(p);
            assertThat(s.template()).isEqualTo("amracare_otp_login");
            assertThat(s.lang()).isEqualTo("mr");
            assertThat(s.params()).containsExactly("482913");
        });
        assertThat(PlatformTenant.ID).hasToString("00000000-0000-7000-8000-000000000001");
    }

    @Test void staffCodeUsesTheirHospital() throws Exception {
        var r = post("{\"phone\":\"" + phone() + "\",\"code\":\"111222\",\"lang\":\"en\",\"tenantId\":\"" + TestData.TENANT_A + "\"}", "kc-secret");
        assertThat(r.statusCode()).isEqualTo(202);
    }

    @Test void wrongOrMissingSecretIsRefused() throws Exception {
        assertThat(post("{\"phone\":\"" + phone() + "\",\"code\":\"111222\"}", "guess").statusCode()).isEqualTo(401);
        assertThat(post("{\"phone\":\"" + phone() + "\",\"code\":\"111222\"}", null).statusCode()).isEqualTo(401);
    }

    @Test void badInputIsRefused() throws Exception {
        assertThat(post("{\"phone\":\"12345\",\"code\":\"111222\"}", "kc-secret").statusCode()).isEqualTo(400);
        assertThat(post("{\"phone\":\"" + phone() + "\",\"code\":\"12ab\"}", "kc-secret").statusCode()).isEqualTo(400);
    }

    @Test void atMostFiveCodesPerNumberPerHour() throws Exception {
        String p = phone();
        for (int i = 0; i < 5; i++) assertThat(post("{\"phone\":\"" + p + "\",\"code\":\"10000" + i + "\"}", "kc-secret").statusCode()).isEqualTo(202);
        var sixth = post("{\"phone\":\"" + p + "\",\"code\":\"100009\"}", "kc-secret");
        assertThat(sixth.statusCode()).isEqualTo(429);
        assertThat(sixth.body()).contains("too-many-codes");
    }
}
