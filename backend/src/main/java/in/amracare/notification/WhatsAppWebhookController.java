package in.amracare.notification;

import in.amracare.shared.IndianMobile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Meta WhatsApp webhook (no login; open in SecurityConfig under /api/webhooks/**).
 *   GET  /api/webhooks/whatsapp  set-up handshake: hub.mode=subscribe and hub.verify_token must match → echo hub.challenge
 *   POST /api/webhooks/whatsapp  replies (STOP / START) and delivery statuses. Signature X-Hub-Signature-256 is checked
 *                                whenever an app secret is configured (always with provider "meta").
 * Answers 200 once processed; Meta retries anything else.
 */
@RestController
@RequestMapping("/api/webhooks/whatsapp")
class WhatsAppWebhookController {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final NotificationProperties props;
    private final InboundReplies replies;
    private final StatusUpdates statuses;

    WhatsAppWebhookController(NotificationProperties props, InboundReplies replies, StatusUpdates statuses) {
        this.props = props; this.replies = replies; this.statuses = statuses;
    }

    private NotificationProperties.Meta meta() { return props.whatsapp() == null ? null : props.whatsapp().meta(); }

    @GetMapping
    ResponseEntity<String> verify(@RequestParam("hub.mode") String mode, @RequestParam("hub.verify_token") String token,
                                  @RequestParam("hub.challenge") String challenge) {
        var m = meta();
        if ("subscribe".equals(mode) && m != null && m.verifyToken() != null && m.verifyToken().equals(token))
            return ResponseEntity.ok(challenge);
        return ResponseEntity.status(403).build();
    }

    @PostMapping
    ResponseEntity<Void> receive(@RequestBody byte[] body, @RequestHeader(value = "X-Hub-Signature-256", required = false) String signature) {
        var m = meta();
        if (m != null && m.appSecret() != null && !m.appSecret().isBlank() && !WebhookSignature.valid(m.appSecret(), body, signature))
            return ResponseEntity.status(401).build();
        JsonNode root = JSON.readTree(body);
        for (JsonNode entry : root.path("entry"))
            for (JsonNode change : entry.path("changes")) {
                JsonNode value = change.path("value");
                for (JsonNode msg : value.path("messages")) {
                    String text = msg.path("text").path("body").asString(msg.path("button").path("text").asString(""));
                    IndianMobile.parse("+" + msg.path("from").asString(""))
                        .ifPresent(from -> replies.handle(from, Channel.WHATSAPP, text));
                }
                for (JsonNode st : value.path("statuses"))
                    statuses.apply(st.path("id").asString(""), st.path("status").asString(""), st.path("errors").path(0).path("code").asInt(0));
            }
        return ResponseEntity.ok().build();
    }
}
