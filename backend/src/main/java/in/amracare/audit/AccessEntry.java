package in.amracare.audit;

import java.util.List;
import java.util.UUID;

/** One opening of a patient's clinical record, as stored in access_log. */
public record AccessEntry(UUID tenantId, UUID facilityId, String actorId, List<String> actorRoles,
                          UUID patientId, String resource, String purpose, String requestId) {
    public AccessEntry {
        if (tenantId == null || actorId == null || patientId == null || resource == null || purpose == null)
            throw new IllegalArgumentException("tenantId, actorId, patientId, resource and purpose are required");
        actorRoles = actorRoles == null ? List.of() : List.copyOf(actorRoles);
    }
}
