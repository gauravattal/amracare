package in.amracare.api;

import in.amracare.support.DatabaseIT;
import in.amracare.support.TestTokens;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.*;

import java.net.URI;
import java.net.http.*;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** A double tap or retry never saves twice. Real HTTP through the full filter chain (request id, security, idempotency). */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, IdempotencyIT.Probe.class})
class IdempotencyIT extends DatabaseIT {
    static final AtomicInteger saves = new AtomicInteger();
    static final AtomicInteger failuresLeft = new AtomicInteger();

    @TestConfiguration
    static class Probe {
        @Bean ProbeController probeController() { return new ProbeController(); }
    }

    @RestController
    static class ProbeController {
        @Idempotent @PostMapping("/api/test/bills")
        String save(@RequestBody String body) {
            if (failuresLeft.getAndDecrement() > 0) throw new IllegalStateException("database down");
            if (body.contains("slow")) sleep(1500);
            return "{\"saved\":" + saves.incrementAndGet() + "}";
        }
        @PostMapping("/api/test/notes") String note(@RequestBody String body) { return "{\"saved\":" + saves.incrementAndGet() + "}"; }
    }

    @LocalServerPort int port;
    final HttpClient http = HttpClient.newHttpClient();

    @BeforeEach void reset() { saves.set(0); failuresLeft.set(0); }

    HttpResponse<String> post(String path, String user, String key, String body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Authorization", "Bearer " + user + ".reception").header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body));
        if (key != null) b.header("Idempotency-Key", key);
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }
    static String key() { return "k-" + UUID.randomUUID(); }

    @Test void doubleTapSavesOnceAndReplaysTheSameAnswer() throws Exception {
        String k = key();
        var first = post("/api/test/bills", "rita", k, "{\"amount\":500}");
        var second = post("/api/test/bills", "rita", k, "{\"amount\":500}");
        assertThat(first.statusCode()).isEqualTo(200);
        assertThat(second.statusCode()).isEqualTo(200);
        assertThat(second.body()).isEqualTo(first.body()).isEqualTo("{\"saved\":1}");
        assertThat(second.headers().firstValue("Idempotent-Replayed")).hasValue("true");
        assertThat(saves.get()).isEqualTo(1);
    }

    @Test void sameKeyWithDifferentBodyIsRefused() throws Exception {
        String k = key();
        post("/api/test/bills", "rita", k, "{\"amount\":500}");
        var r = post("/api/test/bills", "rita", k, "{\"amount\":900}");
        assertThat(r.statusCode()).isEqualTo(422);
        assertThat(r.body()).contains("idempotency-key-reused");
        assertThat(saves.get()).isEqualTo(1);
    }

    @Test void markedEndpointNeedsAKey() throws Exception {
        var r = post("/api/test/bills", "rita", null, "{}");
        assertThat(r.statusCode()).isEqualTo(400);
        assertThat(r.body()).contains("idempotency-key-required");
        assertThat(post("/api/test/notes", "rita", null, "{}").statusCode()).isEqualTo(200);   // unmarked: key optional
    }

    @Test void badKeyIsRefused() throws Exception {
        var r = post("/api/test/bills", "rita", "short", "{}");
        assertThat(r.statusCode()).isEqualTo(400);
        assertThat(r.body()).contains("bad-idempotency-key");
    }

    @Test void aFailedTryCanBeRetriedWithTheSameKey() throws Exception {
        failuresLeft.set(1);
        String k = key();
        assertThat(post("/api/test/bills", "rita", k, "{\"amount\":500}").statusCode()).isEqualTo(500);
        var retry = post("/api/test/bills", "rita", k, "{\"amount\":500}");
        assertThat(retry.statusCode()).isEqualTo(200);
        assertThat(retry.body()).isEqualTo("{\"saved\":1}");
    }

    @Test void secondTapWhileFirstIsStillSavingGets409() throws Exception {
        String k = key();
        var pool = Executors.newSingleThreadExecutor();
        Future<HttpResponse<String>> first = pool.submit(() -> post("/api/test/bills", "rita", k, "{\"note\":\"slow\"}"));
        Thread.sleep(400);
        var second = post("/api/test/bills", "rita", k, "{\"note\":\"slow\"}");
        assertThat(second.statusCode()).isEqualTo(409);
        assertThat(second.headers().firstValue("Retry-After")).hasValue("1");
        assertThat(first.get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
        pool.shutdown();
        assertThat(saves.get()).isEqualTo(1);
    }

    @Test void keysBelongToOneUser() throws Exception {
        String k = key();
        post("/api/test/bills", "rita", k, "{\"amount\":500}");
        var other = post("/api/test/bills", "sunil", k, "{\"amount\":500}");
        assertThat(other.headers().firstValue("Idempotent-Replayed")).isEmpty();
        assertThat(saves.get()).isEqualTo(2);
    }

    static void sleep(long ms) { try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } }
}
