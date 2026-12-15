package in.amracare.notification;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * amracare.notifications.*
 *   whatsapp.provider   fake (default) or meta
 *   whatsapp.meta.*     Meta WhatsApp Cloud API: api-version, phone-number-id, access-token, app-secret (signs
 *                       webhooks), verify-token (webhook set-up handshake), base-url (tests only)
 *   sms.provider        fake (default); a real DLT provider is added when chosen
 *   sms.webhook-secret  shared secret the SMS provider sends in X-Webhook-Secret for inbound replies
 */
@ConfigurationProperties("amracare.notifications")
record NotificationProperties(WhatsApp whatsapp, Sms sms) {
    record WhatsApp(String provider, Meta meta) {}
    record Meta(String apiVersion, String phoneNumberId, String accessToken, String appSecret, String verifyToken, String baseUrl) {}
    record Sms(String provider, String webhookSecret) {}
}
