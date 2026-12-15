package in.amracare.notification;

import in.amracare.shared.Lang;
import in.amracare.shared.IndianMobile;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.*;

/**
 * WhatsApp Business Platform, Cloud API, sending approved templates:
 *   POST {base-url}/{api-version}/{phone-number-id}/messages   Authorization: Bearer {access-token}
 *   {"messaging_product":"whatsapp","to":"919822041112","type":"template",
 *    "template":{"name":"...","language":{"code":"mr"},"components":[{"type":"body","parameters":[{"type":"text","text":"..."}]}]}}
 * Answer mapping:
 *   200 with messages[0].id                         → Accepted
 *   error 131026 (cannot be delivered, e.g. no WhatsApp), 131030 (number not allowed),
 *   132000/132001/132005/132007/132012/132015/132016 (template problems)  → NotDeliverable (fall back to SMS, EC-63)
 *   other 4xx                                       → Rejected
 *   429, 5xx, network                               → exception (the outbox retries)
 * Many "no WhatsApp" failures arrive later as a failed status webhook instead; WhatsAppWebhookController handles those.
 */
@Component
@ConditionalOnProperty(name = "amracare.notifications.whatsapp.provider", havingValue = "meta")
class MetaWhatsAppGateway implements WhatsAppGateway {
    static final Set<Integer> FALL_BACK = Set.of(131026, 131030, 132000, 132001, 132005, 132007, 132012, 132015, 132016);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final RestClient http;
    private final String path;

    MetaWhatsAppGateway(RestClient.Builder builder, NotificationProperties props) {
        var m = Objects.requireNonNull(props.whatsapp().meta(), "amracare.notifications.whatsapp.meta is required");
        this.http = builder
            .baseUrl(m.baseUrl() == null || m.baseUrl().isBlank() ? "https://graph.facebook.com" : m.baseUrl())
            .defaultHeader("Authorization", "Bearer " + Objects.requireNonNull(m.accessToken(), "access-token"))
            .build();
        this.path = "/" + Objects.requireNonNull(m.apiVersion(), "api-version") + "/" + Objects.requireNonNull(m.phoneNumberId(), "phone-number-id") + "/messages";
    }

    @Override
    public SendResult sendTemplate(IndianMobile to, String templateName, Lang lang, List<String> params) {
        var parameters = params.stream().map(p -> Map.of("type", "text", "text", p)).toList();
        var body = Map.of(
            "messaging_product", "whatsapp",
            "to", to.digits(),
            "type", "template",
            "template", Map.of(
                "name", templateName,
                "language", Map.of("code", lang.code()),
                "components", List.of(Map.of("type", "body", "parameters", parameters))));
        try {
            String answer = http.post().uri(path).contentType(MediaType.APPLICATION_JSON).body(JSON.writeValueAsString(body))
                .retrieve().body(String.class);
            String id = JSON.readTree(answer).path("messages").path(0).path("id").asString("");
            if (id.isBlank()) throw new IllegalStateException("WhatsApp answered without a message id");
            return new SendResult.Accepted(id);
        } catch (HttpClientErrorException e) {
            if (e.getStatusCode().value() == 429) throw e;                     // rate limited: retry later
            JsonNode err = JSON.readTree(e.getResponseBodyAsString()).path("error");
            int code = err.path("code").asInt(0);
            String reason = "whatsapp-" + code;
            return FALL_BACK.contains(code) ? new SendResult.NotDeliverable(reason) : new SendResult.Rejected(reason);
        }
    }
}
