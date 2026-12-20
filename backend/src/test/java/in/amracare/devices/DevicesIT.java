package in.amracare.devices;

import in.amracare.support.DatabaseIT;
import in.amracare.support.TestClock;
import in.amracare.support.TestData;
import in.amracare.support.TestTokens;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.*;
import java.time.*;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/** DEV-046 done-when: a revoked device loses access within 1 minute (here: on its very next request), and is told to wipe. */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestTokens.class, TestClock.class})
class DevicesIT extends DatabaseIT {
    @LocalServerPort int port;
    @Autowired TestClock.Settable clock;
    final HttpClient http = HttpClient.newHttpClient();
    final JsonMapper json = JsonMapper.builder().build();
    static final String A = TestData.FACILITY_A.toString();
    final LocalDateTime t0 = LocalDateTime.of(2027, 3, 10, 9, 0);

    @BeforeEach void setUp() { TestData.ensureSeeded(); clock.setIst(t0); }
    @AfterEach void tearDown() throws Exception {
        clock.reset();
        send("PUT", "/api/devices/settings", "ajay.admin", null, Map.of("required", false));
    }

    record Res(int status, JsonNode body, String raw) {}
    Res send(String method, String path, String token, String device, Object body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "application/json").header("X-Facility-Id", A)
            .header("Authorization", "Bearer " + token);
        if (!method.equals("GET")) b.header("Idempotency-Key", "k-" + UUID.randomUUID());
        if (device != null) b.header("X-Device", device);
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        var r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        return new Res(r.statusCode(), r.body().isBlank() ? null : json.readTree(r.body()), r.body());
    }
    Res ok(Res r) { assertThat(r.status()).as(r.raw()).isBetween(200, 204); return r; }
    String code(String name) throws Exception {
        return ok(send("POST", "/api/devices/codes", "ajay.admin", null, Map.of("name", name, "kind", "COUNTER"))).body().get("code").asString();
    }

    @Test void aDeviceIsRegisteredWithAOneTimeCodeThenRevokedRefusedAndWiped() throws Exception {
        assertThat(send("POST", "/api/devices/codes", "rita.reception", null, Map.of("name", "x", "kind", "COUNTER")).status()).isEqualTo(403);
        String code = code("Front desk PC 1");
        assertThat(code).matches("[A-Z2-9]{4}-[A-Z2-9]{4}");
        assertThat(send("POST", "/api/devices/register", "rita.reception", null, Map.of("code", "ZZZZ-ZZZZ")).raw()).contains("device-code-wrong");
        var reg = ok(send("POST", "/api/devices/register", "rita.reception", null, Map.of("code", code.toLowerCase(Locale.ROOT).replace("-", " "),
            "userAgent", "Mozilla/5.0 test"))).body();
        String cred = reg.get("credential").asString(), id = reg.get("deviceId").asString();
        assertThat(cred).startsWith(id + ".");
        assertThat(reg.get("name").asString()).isEqualTo("Front desk PC 1");
        assertThat(send("POST", "/api/devices/register", "rita.reception", null, Map.of("code", code)).raw()).contains("device-code-used");

        // in use: requests pass and the admin sees when it was last used and by whom
        ok(send("GET", "/api/bills", "rita.reception", cred, null));
        var me = ok(send("GET", "/api/devices/me", "rita.reception", cred, null)).body();
        assertThat(me.get("state").asString()).isEqualTo("ACTIVE");
        assertThat(me.get("wipe").asBoolean()).isFalse();
        var listed = findDevice(id);
        assertThat(listed.get("lastSeenAt").isNull()).isFalse();
        assertThat(listed.get("lastSeenName").asString()).isNotBlank();
        assertThat(send("GET", "/api/devices", "rita.reception", null, null).status()).isEqualTo(403);
        // a wrong secret is not this device
        assertThat(send("GET", "/api/bills", "rita.reception", id + ".wrong-secret", null).raw()).contains("device-unknown");
        assertThat(ok(send("GET", "/api/devices/me", "rita.reception", id + ".wrong-secret", null)).body().get("state").asString()).isEqualTo("UNKNOWN");

        // revoked: the very next request is refused, and the device is told to wipe
        assertThat(send("POST", "/api/devices/" + id + "/revoke", "rita.reception", null, Map.of("reason", "x")).status()).isEqualTo(403);
        var rev = ok(send("POST", "/api/devices/" + id + "/revoke", "ajay.admin", null, Map.of("reason", "Stolen from the counter"))).body();
        assertThat(rev.get("state").asString()).isEqualTo("REVOKED");
        var refused = send("GET", "/api/bills", "rita.reception", cred, null);
        assertThat(refused.status()).isEqualTo(403);
        assertThat(refused.body().get("code").asString()).isEqualTo("device-revoked");
        assertThat(send("POST", "/api/bills", "rita.reception", cred, Map.of("patientId", UUID.randomUUID().toString())).status()).isEqualTo(403);
        var told = ok(send("GET", "/api/devices/me", "rita.reception", cred, null)).body();
        assertThat(told.get("state").asString()).isEqualTo("REVOKED");
        assertThat(told.get("wipe").asBoolean()).isTrue();
        assertThat(ok(send("POST", "/api/devices/me/wiped", "rita.reception", cred, null)).body().get("wipe").asBoolean()).isFalse();
        assertThat(findDevice(id).get("wipedAt").isNull()).isFalse();
        assertThat(findDevice(id).get("revokeReason").asString()).isEqualTo("Stolen from the counter");
        assertThat(send("POST", "/api/devices/" + id + "/revoke", "ajay.admin", null, Map.of("reason", "again")).raw()).contains("device-not-active");
        // the same person without the device still works (only the device is removed)
        ok(send("GET", "/api/bills", "rita.reception", null, null));
    }

    @Test void codesExpireAfterTenMinutes() throws Exception {
        String code = code("Tablet");
        clock.setIst(t0.plusMinutes(11));
        assertThat(send("POST", "/api/devices/register", "rita.reception", null, Map.of("code", code)).raw()).contains("device-code-expired");
    }

    @Test void aHospitalCanRequireRegisteredDevices() throws Exception {
        assertThat(send("PUT", "/api/devices/settings", "rita.reception", null, Map.of("required", true)).status()).isEqualTo(403);
        assertThat(ok(send("PUT", "/api/devices/settings", "ajay.admin", null, Map.of("required", true))).body().get("required").asBoolean()).isTrue();
        var refused = send("GET", "/api/bills", "rita.reception", null, null);
        assertThat(refused.status()).isEqualTo(403);
        assertThat(refused.body().get("code").asString()).isEqualTo("device-not-registered");
        ok(send("GET", "/api/me", "rita.reception", null, null));   // the app can still start
        var me = ok(send("GET", "/api/devices/me", "rita.reception", null, null)).body();
        assertThat(me.get("state").asString()).isEqualTo("NONE");
        assertThat(me.get("required").asBoolean()).isTrue();
        // the admin can still give codes; the desk registers and works again
        String cred = ok(send("POST", "/api/devices/register", "rita.reception", null, Map.of("code", code("Desk 2")))).body().get("credential").asString();
        ok(send("GET", "/api/bills", "rita.reception", cred, null));
    }

    JsonNode findDevice(String id) throws Exception {
        for (var d : ok(send("GET", "/api/devices", "ajay.admin", null, null)).body()) if (d.get("id").asString().equals(id)) return d;
        throw new AssertionError("device not listed");
    }
}
