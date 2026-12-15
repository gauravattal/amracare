package in.amracare.messaging;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * Drops duplicate deliveries. RabbitMQ delivers at least once, so every consumer starts with:
 *
 *   @RabbitListener(queues = "amracare.pharmacy-stock")
 *   @Transactional
 *   void on(BillPaid e) {
 *       if (!inbox.firstTime("pharmacy-stock", e.eventId())) return;
 *       TenantScope.apply(jdbc, e.tenantId());
 *       ... work ...
 *   }
 *
 * The inbox row and the work commit together: if the work fails, the row is rolled back and the retry runs again.
 */
@Service
public class Inbox {
    private final JdbcClient jdbc;

    public Inbox(JdbcClient jdbc) { this.jdbc = jdbc; }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean firstTime(String consumer, UUID eventId) {
        if (eventId == null) throw new IllegalArgumentException("event has no eventId");
        return jdbc.sql("INSERT INTO processed_message (consumer, message_id) VALUES (?, ?) ON CONFLICT DO NOTHING")
            .params(consumer, eventId).update() == 1;
    }
}
