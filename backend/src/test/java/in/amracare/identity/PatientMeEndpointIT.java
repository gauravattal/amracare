package in.amracare.identity;

import in.amracare.support.DatabaseIT;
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
class PatientMeEndpointIT extends DatabaseIT {
    @LocalServerPort int port;

    HttpResponse<String> get(String path, String token) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        if (token != null) b.header("Authorization", "Bearer " + token);
        return HttpClient.newHttpClient().send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test void tellsThePatientAppWhoIsSignedIn() throws Exception {
        var r = get("/api/patient/me", "sunita.patient");
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.body()).contains("\"userId\":\"sunita\"", "\"phone\":\"+919800000002\"", "\"name\":\"Sunita Patil\"",
            "\"profiles\":[{\"id\":\"sunita\",\"name\":\"Sunita Patil\",\"self\":true}]");
    }

    @Test void staffTokensDoNotOpenPatientEndpointsAndTheOtherWayRound() throws Exception {
        var staff = get("/api/patient/me", "rita.reception");
        assertThat(staff.statusCode()).isEqualTo(401);
        assertThat(staff.body()).contains("\"code\":\"sign-in-again\"");
        assertThat(get("/api/me", "sunita.patient").statusCode()).isEqualTo(401);
    }

    @Test void needsAToken() throws Exception {
        assertThat(get("/api/patient/me", null).statusCode()).isEqualTo(401);
    }
}
