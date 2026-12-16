package in.amracare.identity;

import in.amracare.support.DatabaseIT;
import in.amracare.support.TestData;
import in.amracare.support.TestTokens;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;

import java.net.URI;
import java.net.http.*;

import static org.assertj.core.api.Assertions.assertThat;

@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestTokens.class)
class MeEndpointIT extends DatabaseIT {
    @LocalServerPort int port;

    HttpResponse<String> me(String token) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/me"));
        if (token != null) b.header("Authorization", "Bearer " + token);
        return HttpClient.newHttpClient().send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test void tellsTheAppWhoIsSignedIn() throws Exception {
        TestData.ensureSeeded();
        var r = me("rita.reception");
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.body()).contains("\"userId\":\"rita\"", "\"tenantId\":\"" + TestData.TENANT_A + "\"", TestData.FACILITY_A.toString(),
            "\"roles\":[\"reception\"]", "PATIENT_REGISTER", "PAYMENT_COLLECT",
            "\"facilities\":[{\"id\":\"" + TestData.FACILITY_A + "\",\"name\":\"Main\"}]").doesNotContain("PRESCRIPTION_WRITE");
    }

    @Test void needsAToken() throws Exception {
        assertThat(me(null).statusCode()).isEqualTo(401);
    }
}
