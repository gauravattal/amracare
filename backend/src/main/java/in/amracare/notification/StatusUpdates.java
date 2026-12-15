package in.amracare.notification;

import in.amracare.tenancy.TenantScope;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.UUID;

/**
 * Applies provider delivery reports. Status only moves forward: sent → delivered → read. A WhatsApp "failed" with
 * a fall-back error code (MetaWhatsAppGateway.FALL_BACK) re-sends the message by SMS (EC-63); other failures mark it failed.
 */
@Component
class StatusUpdates {
    private static final Map<String, Integer> RANK = Map.of("sent", 1, "delivered", 2, "read", 3);
    private final JdbcClient jdbc;
    private final Delivery delivery;

    StatusUpdates(JdbcClient jdbc, Delivery delivery) { this.jdbc = jdbc; this.delivery = delivery; }

    @Transactional
    void apply(String providerId, String providerStatus, int errorCode) {
        var ref = jdbc.sql("SELECT tenant_id, message_id, channel FROM notification_ref WHERE provider_id = ?").param(providerId)
            .query((rs, n) -> new Object[]{rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3)}).optional();
        if (ref.isEmpty()) return;                                     // not ours, or an old message
        UUID tenant = (UUID) ref.get()[0], message = (UUID) ref.get()[1];
        String channel = (String) ref.get()[2];
        TenantScope.apply(jdbc, tenant);
        if ("failed".equals(providerStatus)) {
            if ("whatsapp".equals(channel) && MetaWhatsAppGateway.FALL_BACK.contains(errorCode)) {
                delivery.fallBackToSms(tenant, message, "whatsapp-" + errorCode);
            } else {
                jdbc.sql("UPDATE notification_message SET status = 'failed', error = ?, updated_at = now() WHERE id = ? AND channel = ?")
                    .params(channel + "-" + errorCode, message, channel).update();
            }
            return;
        }
        Integer rank = RANK.get(providerStatus);
        if (rank == null) return;
        String current = jdbc.sql("SELECT status FROM notification_message WHERE id = ?").param(message).query(String.class).single();
        if (RANK.getOrDefault(current, 0) < rank)
            jdbc.sql("UPDATE notification_message SET status = ?, updated_at = now() WHERE id = ?").params(providerStatus, message).update();
    }
}
