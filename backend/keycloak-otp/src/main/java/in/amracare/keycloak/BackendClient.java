package in.amracare.keycloak;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * Asks the AmraCare backend to deliver a code: POST {AMRACARE_OTP_BACKEND_URL}/internal/notifications/otp with
 * header X-Internal-Secret = AMRACARE_INTERNAL_SECRET. Both come from Keycloak's environment.
 */
final class BackendClient {
    enum Result { SENT, TOO_MANY, FAILED }

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final String baseUrl, secret;

    BackendClient(String baseUrl, String secret) { this.baseUrl = baseUrl; this.secret = secret; }

    static BackendClient fromEnvironment() {
        return new BackendClient(System.getenv().getOrDefault("AMRACARE_OTP_BACKEND_URL", "http://localhost:8080"),
                                 System.getenv().getOrDefault("AMRACARE_INTERNAL_SECRET", ""));
    }

    Result send(String phoneE164, String code, String lang, String tenantId) {
        String json = "{\"phone\":\"" + phoneE164 + "\",\"code\":\"" + code + "\",\"lang\":\"" + lang + "\""
            + (tenantId == null || !tenantId.matches("[0-9a-fA-F-]{36}") ? "" : ",\"tenantId\":\"" + tenantId + "\"") + "}";
        try {
            var r = http.send(HttpRequest.newBuilder(URI.create(baseUrl + "/internal/notifications/otp"))
                .timeout(Duration.ofSeconds(10)).header("Content-Type", "application/json").header("X-Internal-Secret", secret)
                .POST(HttpRequest.BodyPublishers.ofString(json)).build(), HttpResponse.BodyHandlers.discarding());
            if (r.statusCode() == 202) return Result.SENT;
            if (r.statusCode() == 429) return Result.TOO_MANY;
            return Result.FAILED;
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            return Result.FAILED;
        }
    }
}
