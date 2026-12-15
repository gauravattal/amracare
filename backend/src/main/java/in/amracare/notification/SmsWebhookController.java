package in.amracare.notification;

import in.amracare.shared.IndianMobile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Replies to our SMS, forwarded by the SMS provider:
 *   POST /api/webhooks/sms/inbound   {"from": "+919822041112", "text": "STOP"}   header X-Webhook-Secret
 *   POST /api/webhooks/sms/status    {"id": "<provider id>", "status": "delivered|failed", "code": 0}
 * The secret is required whenever amracare.notifications.sms.webhook-secret is set (always outside local use).
 * When a real provider is chosen, its own format is translated here.
 */
@RestController
@RequestMapping("/api/webhooks/sms")
class SmsWebhookController {
    private final NotificationProperties props;
    private final InboundReplies replies;
    private final StatusUpdates statuses;

    SmsWebhookController(NotificationProperties props, InboundReplies replies, StatusUpdates statuses) {
        this.props = props; this.replies = replies; this.statuses = statuses;
    }

    private boolean allowed(String given) {
        String secret = props.sms() == null ? null : props.sms().webhookSecret();
        if (secret == null || secret.isBlank()) return true;
        return given != null && MessageDigest.isEqual(secret.getBytes(StandardCharsets.UTF_8), given.getBytes(StandardCharsets.UTF_8));
    }

    @PostMapping("/inbound")
    ResponseEntity<Map<String, String>> inbound(@RequestBody Map<String, String> body, @RequestHeader(value = "X-Webhook-Secret", required = false) String secret) {
        if (!allowed(secret)) return ResponseEntity.status(401).build();
        var from = IndianMobile.parse(body.get("from"));
        if (from.isEmpty()) return ResponseEntity.ok(Map.of("result", "ignored"));
        return ResponseEntity.ok(Map.of("result", replies.handle(from.get(), Channel.SMS, body.get("text"))));
    }

    @PostMapping("/status")
    ResponseEntity<Void> status(@RequestBody Map<String, Object> body, @RequestHeader(value = "X-Webhook-Secret", required = false) String secret) {
        if (!allowed(secret)) return ResponseEntity.status(401).build();
        Object code = body.getOrDefault("code", 0);
        statuses.apply(String.valueOf(body.get("id")), String.valueOf(body.get("status")), code instanceof Number n ? n.intValue() : 0);
        return ResponseEntity.ok().build();
    }
}
