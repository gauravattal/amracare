package in.amracare.notification;

import in.amracare.shared.Lang;
import in.amracare.shared.IndianMobile;
import in.amracare.tenancy.PlatformTenant;
import in.amracare.tenancy.TenantScope;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import java.util.UUID;

/**
 * Called only by AmraCare's Keycloak extension to deliver a login code (template otp.login, WhatsApp then SMS).
 *   POST /internal/notifications/otp   header X-Internal-Secret
 *   {"phone": "+919822041112", "code": "482913", "lang": "mr", "tenantId": "<uuid or absent for patients>"}
 *   → 202 {"id": "<message id>"}; 401 wrong secret; 400 bad input; 429 more than 5 codes to this number in an hour
 * Keycloak makes and checks the code; this endpoint only sends it and never stores whether it was right.
 * /internal/** is open in SecurityConfig but must never be routed from the internet (Traefik routes /api only).
 */
@RestController
@RequestMapping("/internal/notifications")
class OtpDeliveryController {
    static final int MAX_PER_HOUR = 5;
    private final Notifications notifications;
    private final JdbcClient jdbc;
    private final String secret;

    OtpDeliveryController(Notifications notifications, JdbcClient jdbc, @Value("${amracare.internal-secret:}") String secret) {
        this.notifications = notifications; this.jdbc = jdbc; this.secret = secret;
    }

    record OtpRequest(String phone, String code, String lang, UUID tenantId) {}

    @PostMapping("/otp")
    @Transactional
    ResponseEntity<Map<String, Object>> send(@RequestBody OtpRequest r, @RequestHeader(value = "X-Internal-Secret", required = false) String given) {
        if (secret.isBlank() || given == null || !MessageDigest.isEqual(secret.getBytes(StandardCharsets.UTF_8), given.getBytes(StandardCharsets.UTF_8)))
            return ResponseEntity.status(401).build();
        var phone = IndianMobile.parse(r.phone());
        if (phone.isEmpty() || r.code() == null || !r.code().matches("\\d{6}"))
            return ResponseEntity.badRequest().body(Map.of("code", "bad-input"));
        Lang lang;
        try { lang = r.lang() == null ? Lang.EN : Lang.of(r.lang()); } catch (IllegalArgumentException e) { lang = Lang.EN; }
        UUID tenant = r.tenantId() == null ? PlatformTenant.ID : r.tenantId();

        TenantScope.apply(jdbc, tenant);
        long recent = jdbc.sql("""
                SELECT count(*) FROM notification_message
                WHERE phone = ? AND template_code = 'otp.login' AND created_at > now() - interval '1 hour'""")
            .param(phone.get().e164()).query(Long.class).single();
        if (recent >= MAX_PER_HOUR)
            return ResponseEntity.status(429).header("Retry-After", "3600").body(Map.of("code", "too-many-codes"));

        var q = notifications.send(new NotificationRequest(tenant, null, phone.get().e164(), lang, "otp.login", Map.of("code", r.code()), null));
        return ResponseEntity.status(202).body(Map.of("id", q.id()));
    }
}
