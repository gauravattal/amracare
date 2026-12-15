package in.amracare.audit;

import java.util.Map;
import java.util.UUID;

/** One change, as stored in audit_event. Use AuditLog.record(...) rather than building these by hand. */
public record AuditEntry(UUID tenantId, UUID facilityId, String actorId, java.util.List<String> actorRoles,
                         String action, String entityType, UUID entityId, Map<String, Object> details, String requestId) {
    public AuditEntry {
        if (tenantId == null || actorId == null || action == null || entityType == null)
            throw new IllegalArgumentException("tenantId, actorId, action and entityType are required");
        details = details == null ? Map.of() : Map.copyOf(details);
        actorRoles = actorRoles == null ? java.util.List.of() : java.util.List.copyOf(actorRoles);
    }
}
