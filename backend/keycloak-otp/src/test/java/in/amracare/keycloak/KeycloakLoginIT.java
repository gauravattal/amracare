package in.amracare.keycloak;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.Testcontainers;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.MountableFile;

import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.*;

import static org.assertj.core.api.Assertions.*;

/**
 * The real thing: Keycloak 26.4.7 with this extension and infra/keycloak/amracare-realm.json, logins driven like a
 * browser (cookies, forms, redirects, PKCE), and a stand-in AmraCare backend that records the codes Keycloak asks it to send.
 * Also proves the realm file imports. Needs Docker (runs in CI).
 */
@EnabledIf("docker")
class KeycloakLoginIT {
    static final String TENANT = "0193b7a0-0000-7000-8000-00000000000a", FACILITY = "0193b7a0-0000-7000-8000-0000000000f1";
    static final Map<String, Map<String, String>> sent = new ConcurrentHashMap<>();   // phone → last request fields
    static HttpServer backend;
    static GenericContainer<?> keycloak;
    static String base;

    static boolean docker() { try { return DockerClientFactory.instance().isDockerAvailable(); } catch (Throwable t) { return false; } }

    @BeforeAll static void start() throws Exception {
        backend = HttpServer.create(new InetSocketAddress(0), 0);
        backend.createContext("/internal/notifications/otp", ex -> {
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            boolean ok = "test-secret".equals(ex.getRequestHeaders().getFirst("X-Internal-Secret"));
            if (ok) {
                Map<String, String> f = new HashMap<>();
                Matcher m = Pattern.compile("\"(\\w+)\":\"([^\"]*)\"").matcher(body);
                while (m.find()) f.put(m.group(1), m.group(2));
                sent.put(f.get("phone"), f);
            }
            ex.sendResponseHeaders(ok ? 202 : 401, -1);
            ex.close();
        });
        backend.start();
        Testcontainers.exposeHostPorts(backend.getAddress().getPort());

        keycloak = new GenericContainer<>("quay.io/keycloak/keycloak:" + System.getProperty("amracare.keycloakVersion"))
            .withCommand("start-dev", "--import-realm")
            .withEnv("KC_BOOTSTRAP_ADMIN_USERNAME", "admin").withEnv("KC_BOOTSTRAP_ADMIN_PASSWORD", "admin")
            .withEnv("AMRACARE_OTP_BACKEND_URL", "http://host.testcontainers.internal:" + backend.getAddress().getPort())
            .withEnv("AMRACARE_INTERNAL_SECRET", "test-secret")
            .withCopyFileToContainer(MountableFile.forHostPath(System.getProperty("amracare.extensionJar")), "/opt/keycloak/providers/amracare-keycloak-otp.jar")
            .withCopyFileToContainer(MountableFile.forHostPath(System.getProperty("amracare.realmFile")), "/opt/keycloak/data/import/amracare-realm.json")
            .withExposedPorts(8080)
            .waitingFor(Wait.forHttp("/realms/amracare").forPort(8080).withStartupTimeout(Duration.ofMinutes(4)));
        keycloak.start();
        base = "http://" + keycloak.getHost() + ":" + keycloak.getMappedPort(8080);

        createUser("rita.reception", "reception", "+919811100001", "mr", true);
        createUser("lock.test", "doctor", "+919811100002", null, true);
        createUser("patient-9822100003", "patient", "+919822100003", null, false);
    }

    @AfterAll static void stop() { if (keycloak != null) keycloak.stop(); if (backend != null) backend.stop(0); }

    // ---------- tests ----------

    @Test void staffSignInWithPasswordAndACodeSentInTheirLanguage() throws Exception {
        var b = new Browser();
        String page = b.start("amracare-web", "http://localhost:5173/callback");
        page = b.submit(page, "kc-form-login", Map.of("username", "rita.reception", "password", "Str0ng-pass-123"));
        assertThat(page).contains("kc-otp-form").contains("+91 98xxxxx001");
        var req = sent.get("+919811100001");
        assertThat(req).containsEntry("lang", "mr").containsEntry("tenantId", TENANT);
        assertThat(req.get("code")).matches("\\d{6}");

        String wrongCode = req.get("code").equals("000000") ? "111111" : "000000";
        page = b.submit(page, "kc-otp-form", Map.of("otp", wrongCode));
        assertThat(page).contains("kc-otp-form").contains("हा कोड चुकीचा आहे");          // Marathi error, tries left shown

        String location = b.submitExpectRedirect(page, "kc-otp-form", Map.of("otp", req.get("code")));
        assertThat(location).startsWith("http://localhost:5173/callback").contains("code=");
        String token = b.exchange(location, "amracare-web", "http://localhost:5173/callback");
        assertThat(token).contains("\"tenant_id\":\"" + TENANT + "\"").contains(FACILITY).contains("reception");
    }

    @Test void patientSignInWithOnlyTheirMobileNumber() throws Exception {
        // Exactly what the mobile app sends (mobile/src/auth.ts): its own redirect URI and offline access.
        String app = "in.amracare.patient:/callback";
        var b = new Browser();
        String page = b.start("amracare-patient", app, "openid profile offline_access");
        assertThat(page).contains("kc-phone-form");
        page = b.submit(page, "kc-phone-form", Map.of("phone", "98221 00003"));
        assertThat(page).contains("kc-otp-form");
        var req = sent.get("+919822100003");
        assertThat(req).doesNotContainKey("tenantId");                 // patients: the backend uses the platform tenant
        String location = b.submitExpectRedirect(page, "kc-otp-form", Map.of("otp", req.get("code")));
        assertThat(location).startsWith(app).contains("code=");
        // What the backend's PatientClaims needs (DEV-015): patient-app client, patient role and the phone number;
        // offline_access so the app stays signed in for weeks.
        assertThat(b.exchange(location, "amracare-patient", app))
            .contains("\"azp\":\"amracare-patient\"", "\"patient\"", "\"phone_number\":\"+919822100003\"", "offline_access")
            .doesNotContain("tenant_id");
    }

    @Test void unknownOrBadNumbersAreRefusedWithoutSendingAnything() throws Exception {
        var b = new Browser();
        String page = b.start("amracare-patient", "http://localhost:8081/cb");
        String after = b.submit(page, "kc-phone-form", Map.of("phone", "98990 00000"));
        assertThat(after).contains("kc-phone-form").contains("No account uses this number");
        assertThat(sent).doesNotContainKey("+919899000000");
        after = b.submit(after, "kc-phone-form", Map.of("phone", "12345"));
        assertThat(after).contains("Enter a 10-digit Indian mobile number");
    }

    @Test void fiveWrongCodesEndTheAttemptAndResendNeedsAPause() throws Exception {
        var b = new Browser();
        String page = b.start("amracare-web", "http://localhost:5173/callback");
        page = b.submit(page, "kc-form-login", Map.of("username", "lock.test", "password", "Str0ng-pass-123"));
        String code = sent.get("+919811100002").get("code");
        String resend = b.submit(page, "kc-otp-resend", Map.of("resend", "true"));
        assertThat(resend).contains("wait 30 seconds");
        String wrong = code.equals("000000") ? "111111" : "000000";
        String last = resend;
        for (int i = 0; i < 5; i++) last = b.submit(last, "kc-otp-form", Map.of("otp", wrong));
        assertThat(last).contains("Too many wrong codes").doesNotContain("kc-otp-form");
    }

    // ---------- a tiny browser ----------

    /**
     * Keeps cookies by hand: Keycloak marks its login cookies Secure (SameSite=None), and Java's CookieManager will not
     * send Secure cookies over the plain HTTP of a test container.
     */
    static final class Browser {
        final HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
        final Map<String, String> cookies = new LinkedHashMap<>();
        final String verifier = UUID.randomUUID() + "-" + UUID.randomUUID();

        HttpResponse<String> send(HttpRequest.Builder req) throws Exception {
            if (!cookies.isEmpty()) {
                StringJoiner c = new StringJoiner("; ");
                cookies.forEach((k, v) -> c.add(k + "=" + v));
                req.header("Cookie", c.toString());
            }
            var r = http.send(req.build(), HttpResponse.BodyHandlers.ofString());
            for (String sc : r.headers().allValues("Set-Cookie")) {
                String pair = sc.split(";", 2)[0];
                int eq = pair.indexOf('=');
                if (eq > 0) cookies.put(pair.substring(0, eq).trim(), pair.substring(eq + 1).trim());
            }
            return r;
        }

        String start(String client, String redirect) throws Exception { return start(client, redirect, "openid"); }

        String start(String client, String redirect, String scope) throws Exception {
            String challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
            String url = base + "/realms/amracare/protocol/openid-connect/auth?client_id=" + client + "&response_type=code&scope=" + enc(scope)
                + "&redirect_uri=" + enc(redirect) + "&state=s1&code_challenge=" + challenge + "&code_challenge_method=S256";
            var r = send(HttpRequest.newBuilder(URI.create(url)));
            assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
            return r.body();
        }

        HttpResponse<String> post(String page, String formId, Map<String, String> fields) throws Exception {
            Matcher tag = Pattern.compile("<form[^>]*id=\"" + formId + "\"[^>]*>").matcher(page);
            assertThat(tag.find()).as("form " + formId + " in page:\n" + page).isTrue();
            Matcher action = Pattern.compile("action=\"([^\"]+)\"").matcher(tag.group());
            assertThat(action.find()).isTrue();
            String url = action.group(1).replace("&amp;", "&");
            StringJoiner body = new StringJoiner("&");
            fields.forEach((k, v) -> body.add(enc(k) + "=" + enc(v)));
            return send(HttpRequest.newBuilder(URI.create(url)).header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString())));
        }

        String submit(String page, String formId, Map<String, String> fields) throws Exception {
            var r = post(page, formId, fields);
            assertThat(r.statusCode()).as(r.body()).isNotIn(302, 303);
            return r.body();
        }

        String submitExpectRedirect(String page, String formId, Map<String, String> fields) throws Exception {
            var r = post(page, formId, fields);
            assertThat(r.statusCode()).as(r.body()).isIn(302, 303);
            return r.headers().firstValue("Location").orElseThrow();
        }

        /** Swaps the code for tokens and returns the access token's claims as JSON text. */
        String exchange(String location, String client, String redirect) throws Exception {
            String code = Pattern.compile("[?&]code=([^&]+)").matcher(location).results().findFirst().orElseThrow().group(1);
            String form = "grant_type=authorization_code&client_id=" + client + "&code=" + code + "&redirect_uri=" + enc(redirect) + "&code_verifier=" + enc(verifier);
            var r = http.send(HttpRequest.newBuilder(URI.create(base + "/realms/amracare/protocol/openid-connect/token"))
                .header("Content-Type", "application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(form)).build(),
                HttpResponse.BodyHandlers.ofString());
            assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
            String jwt = Pattern.compile("\"access_token\":\"([^\"]+)\"").matcher(r.body()).results().findFirst().orElseThrow().group(1);
            return new String(Base64.getUrlDecoder().decode(jwt.split("\\.")[1]), StandardCharsets.UTF_8);
        }
    }

    // ---------- admin API ----------

    static void createUser(String username, String role, String phone, String locale, boolean staff) throws Exception {
        var http = HttpClient.newHttpClient();
        var tok = http.send(HttpRequest.newBuilder(URI.create(base + "/realms/master/protocol/openid-connect/token"))
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString("grant_type=password&client_id=admin-cli&username=admin&password=admin")).build(),
            HttpResponse.BodyHandlers.ofString()).body();
        String admin = Pattern.compile("\"access_token\":\"([^\"]+)\"").matcher(tok).results().findFirst().orElseThrow().group(1);
        String attrs = "\"phone_number\":[\"" + phone + "\"]"
            + (staff ? ",\"tenant_id\":[\"" + TENANT + "\"],\"facility_ids\":[\"" + FACILITY + "\"]" : "")
            + (locale == null ? "" : ",\"locale\":[\"" + locale + "\"]");
        String user = "{\"username\":\"" + username + "\",\"enabled\":true,\"firstName\":\"Test\",\"lastName\":\"User\",\"email\":\"" + username
            + "@example.test\",\"emailVerified\":true,\"attributes\":{" + attrs + "},\"credentials\":[{\"type\":\"password\",\"value\":\"Str0ng-pass-123\",\"temporary\":false}]}";
        var created = http.send(HttpRequest.newBuilder(URI.create(base + "/admin/realms/amracare/users")).header("Authorization", "Bearer " + admin)
            .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(user)).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        String id = created.headers().firstValue("Location").orElseThrow().replaceAll(".*/", "");
        String roleJson = http.send(HttpRequest.newBuilder(URI.create(base + "/admin/realms/amracare/roles/" + role)).header("Authorization", "Bearer " + admin).build(),
            HttpResponse.BodyHandlers.ofString()).body();
        var mapped = http.send(HttpRequest.newBuilder(URI.create(base + "/admin/realms/amracare/users/" + id + "/role-mappings/realm"))
            .header("Authorization", "Bearer " + admin).header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString("[" + roleJson + "]")).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(mapped.statusCode()).as(mapped.body()).isEqualTo(204);
    }

    static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }
}
