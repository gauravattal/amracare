package in.amracare.messaging;

import java.util.UUID;

/**
 * Every event that leaves the application through RabbitMQ implements this. Rules:
 *   - a Java record, annotated @org.springframework.modulith.events.Externalized("amracare.events::<routing.key>")
 *     with a routing key "entity.past-tense-verb", e.g. "bill.paid";
 *   - eventId is a new UUIDv7 (Ids.newId()) made when the event is created; consumers use it to drop duplicates;
 *   - tenantId says which hospital; consumers call TenantScope.apply with it;
 *   - only ids, codes, amounts and dates: never names, phone numbers or clinical text.
 */
public interface IntegrationEvent {
    UUID eventId();
    UUID tenantId();
}
