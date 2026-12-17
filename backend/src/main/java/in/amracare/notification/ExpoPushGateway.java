package in.amracare.notification;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

import java.util.*;

/**
 * Expo push service (https://docs.expo.dev/push-notifications/sending-notifications/): free, no per-message charge.
 * amracare.notifications.push.provider=expo; push.expo.access-token is optional ("enhanced security" in the Expo
 * project); push.expo.base-url is for tests. Android needs the app built with Firebase credentials (handbook 10a).
 */
@Component
@ConditionalOnProperty(name = "amracare.notifications.push.provider", havingValue = "expo")
class ExpoPushGateway implements PushGateway {
    private final RestClient http;

    ExpoPushGateway(RestClient.Builder builder, NotificationProperties props) {
        var expo = props.push() == null ? null : props.push().expo();
        String base = expo == null || expo.baseUrl() == null || expo.baseUrl().isBlank() ? "https://exp.host" : expo.baseUrl();
        var b = builder.clone().baseUrl(base).defaultHeader("Accept", "application/json");
        if (expo != null && expo.accessToken() != null && !expo.accessToken().isBlank())
            b.defaultHeader("Authorization", "Bearer " + expo.accessToken());
        this.http = b.build();
    }

    @Override
    public List<Result> send(List<Push> pushes) {
        if (pushes.isEmpty()) return List.of();
        List<Map<String, Object>> body = new ArrayList<>();
        for (Push p : pushes)
            body.add(Map.of("to", p.token(), "title", p.title(), "body", p.body(), "data", p.data(), "sound", "default",
                "channelId", "default", "priority", "high"));
        JsonNode answer = http.post().uri("/--/api/v2/push/send").contentType(MediaType.APPLICATION_JSON).body(body)
            .retrieve().body(JsonNode.class);
        List<Result> out = new ArrayList<>();
        JsonNode data = answer == null ? null : answer.get("data");
        for (int i = 0; i < pushes.size(); i++) {
            JsonNode t = data == null ? null : data.get(i);
            if (t == null) out.add(new Result.Failed("no answer"));
            else if ("ok".equals(t.path("status").asString())) out.add(new Result.Ok(t.path("id").asString()));
            else if ("DeviceNotRegistered".equals(t.path("details").path("error").asString()))
                out.add(new Result.Gone("DeviceNotRegistered"));
            else out.add(new Result.Failed(t.path("message").asString("error")));
        }
        return out;
    }
}
