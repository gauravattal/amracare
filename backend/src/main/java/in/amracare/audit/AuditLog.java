package in.amracare.audit;

import in.amracare.identity.CurrentUser;
import in.amracare.identity.CurrentUserProvider;
import in.amracare.identity.Role;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.UUID;

/**
 * The public API of the audit module. Other modules call record(...) inside the transaction that makes a change.
 * Clinical reads are logged with @ClinicalRead instead of calling this directly.
 */
@Service
public class AuditLog {
    private final AuditSink sink;
    private final CurrentUserProvider users;

    public AuditLog(AuditSink sink, CurrentUserProvider users) { this.sink = sink; this.users = users; }

    /** Logs a change by the signed-in user. Refuses if nobody is signed in: use recordSystem for jobs. */
    public void record(String action, String entityType, UUID entityId, UUID facilityId, Map<String, Object> details) {
        CurrentUser u = users.current().orElseThrow(() -> new IllegalStateException("no signed-in user to audit"));
        sink.write(new AuditEntry(u.tenantId(), facilityId, u.userId(), roleNames(u), action, entityType, entityId, details, RequestIds.current()));
    }

    /** Logs a change made by a scheduled job or message consumer; actor is "system:<job>". */
    public void recordSystem(UUID tenantId, String job, String action, String entityType, UUID entityId, Map<String, Object> details) {
        sink.write(new AuditEntry(tenantId, null, "system:" + job, java.util.List.of(), action, entityType, entityId, details, RequestIds.current()));
    }

    static java.util.List<String> roleNames(CurrentUser u) {
        return u.roles().stream().map(Role::claimName).sorted().toList();
    }
}
