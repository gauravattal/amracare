package in.amracare.notification;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

/** DEV-026A: the Expo push call and its answer mapping, against a stand-in server (no network). */
class ExpoPushGatewayTest {
    MockRestServiceServer server;
    ExpoPushGateway gateway;

    @BeforeEach void setUp() {
        RestClient.Builder b = RestClient.builder();
        server = MockRestServiceServer.bindTo(b).build();
        gateway = new ExpoPushGateway(b, new NotificationProperties(null, null,
            new NotificationProperties.Push("expo", new NotificationProperties.Expo("expo-tok", "https://expo.test"))));
    }

    static PushGateway.Push push(String token) {
        return new PushGateway.Push(token, "+919822041112", "Sai Clinic", "Token 11", Map.of("type", "message", "id", "m1"));
    }

    @Test void sendsAllPushesInOneCallAndMapsEachAnswer() {
        server.expect(requestTo("https://expo.test/--/api/v2/push/send"))
            .andExpect(method(HttpMethod.POST))
            .andExpect(header("Authorization", "Bearer expo-tok"))
            .andExpect(jsonPath("$[0].to").value("ExponentPushToken[a]"))
            .andExpect(jsonPath("$[0].title").value("Sai Clinic"))
            .andExpect(jsonPath("$[0].data.id").value("m1"))
            .andExpect(jsonPath("$[2].to").value("ExponentPushToken[c]"))
            .andRespond(withSuccess("""
                {"data":[{"status":"ok","id":"t-1"},
                         {"status":"error","message":"gone","details":{"error":"DeviceNotRegistered"}},
                         {"status":"error","message":"too big","details":{"error":"MessageTooBig"}}]}""", MediaType.APPLICATION_JSON));
        var r = gateway.send(List.of(push("ExponentPushToken[a]"), push("ExponentPushToken[b]"), push("ExponentPushToken[c]")));
        assertThat(r).containsExactly(new PushGateway.Result.Ok("t-1"), new PushGateway.Result.Gone("DeviceNotRegistered"),
            new PushGateway.Result.Failed("too big"));
        server.verify();
    }

    @Test void expoDownThrowsSoTheInboxStillHasTheMessage() {
        server.expect(requestTo("https://expo.test/--/api/v2/push/send")).andRespond(withServerError());
        assertThatThrownBy(() -> gateway.send(List.of(push("ExponentPushToken[a]")))).isInstanceOf(RuntimeException.class);
    }

    @Test void nothingToSendCallsNothing() {
        assertThat(gateway.send(List.of())).isEmpty();
        server.verify();
    }
}
