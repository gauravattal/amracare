package in.amracare.api;

import in.amracare.support.DatabaseIT;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.net.URI;
import java.net.http.*;
import java.nio.file.*;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Writes the staff API description to api/openapi.json (repository root). Run the tests after changing any /api
 * endpoint and commit the file; CI fails when the committed file differs from what the code produces, and its
 * breaking-change check (oasdiff) compares the file with the previous version.
 */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class OpenApiSpecIT extends DatabaseIT {
    static final Path SPEC = Path.of("../api/openapi.json");
    @LocalServerPort int port;

    @Test void writesTheStaffApiDescription() throws Exception {
        var r = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/v3/api-docs/staff")).build(),
            HttpResponse.BodyHandlers.ofString());
        assertThat(r.statusCode()).isEqualTo(200);
        String spec = r.body().replace("\r\n", "\n").stripTrailing() + "\n";
        assertThat(spec).contains("\"/api/me\"", "\"MeResponse\"").doesNotContain("/api/webhooks", "/internal/", "/api/ops", "localhost");
        Files.writeString(SPEC, spec);
    }
}
