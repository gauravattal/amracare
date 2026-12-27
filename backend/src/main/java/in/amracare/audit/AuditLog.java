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
        var system = SYSTEM.get();
        if (system != null) {   // DEV-047: work done for nobody signed in (a patient's web booking), as "system:<job>"
            sink.write(new AuditEntry(system.tenantId(), facilityId, "system:" + system.job(), java.util.List.of(), action, entityType, entityId, details, RequestIds.current()));
            return;
        }
        CurrentUser u = users.current().orElseThrow(() -> new IllegalStateException("no signed-in user to audit"));
        sink.write(new AuditEntry(u.tenantId(), facilityId, u.userId(), roleNames(u), action, entityType, entityId, details, RequestIds.current()));
    }

    /**
     * DEV-053: logs a refused attempt by the signed-in user in its own transaction, so it stays although the request
     * fails (a nurse scanning the wrong patient's wristband).
     */
    public void recordRefused(String action, String entityType, UUID entityId, UUID facilityId, Map<String, Object> details) {
        CurrentUser u = users.current().orElseThrow(() -> new IllegalStateException("no signed-in user to audit"));
        sink.writeKept(new AuditEntry(u.tenantId(), facilityId, u.userId(), roleNames(u), action, entityType, entityId, details, RequestIds.current()));
    }

    private record SystemActor(UUID tenantId, String job) {}
    private static final ThreadLocal<SystemActor> SYSTEM = new ThreadLocal<>();

    /**
     * DEV-047: runs work for nobody signed in (a patient booking on the web page) so that the record(...) calls inside
     * it are logged as "system:<job>" in that hospital. Only for public pages that have checked their own link code.
     */
    public <T> T asSystem(UUID tenantId, String job, java.util.function.Supplier<T> work) {
        SystemActor before = SYSTEM.get();
        SYSTEM.set(new SystemActor(tenantId, job));
        try { return work.get(); } finally { if (before == null) SYSTEM.remove(); else SYSTEM.set(before); }
    }

    /**
     * DEV-048 (EC-68): logs what an AmraCare support engineer saw in a hospital, in that hospital's own audit log, as
     * "support:<engineer id>" (never the engineer's own tenant). The details carry the grant id.
     */
    public void recordSupport(UUID tenantId, String engineerId, String action, String entityType, UUID entityId, Map<String, Object> details) {
        sink.write(new AuditEntry(tenantId, null, "support:" + engineerId, java.util.List.of("platform-ops"), action, entityType, entityId, details, RequestIds.current()));
    }

    /** Logs a change made by a scheduled job or message consumer; actor is "system:<job>". */
    public void recordSystem(UUID tenantId, String job, String action, String entityType, UUID entityId, Map<String, Object> details) {
        sink.write(new AuditEntry(tenantId, null, "system:" + job, java.util.List.of(), action, entityType, entityId, details, RequestIds.current()));
    }

    /**
     * DEV-093 (EC-09): one access_log row for a clinical read by the signed-in user, where the patient is not a
     * parameter of the method (so @ClinicalRead cannot find it). Kept even if the request later fails.
     */
    public void recordRead(UUID patientId, UUID facilityId, String resource, String purpose) {
        CurrentUser u = users.current().orElseThrow(() -> new IllegalStateException("clinical read without a signed-in user"));
        sink.write(new AccessEntry(u.tenantId(), facilityId, u.userId(), roleNames(u), patientId, resource, purpose, RequestIds.current()));
    }

    static java.util.List<String> roleNames(CurrentUser u) {
        return u.roles().stream().map(Role::claimName).sorted().toList();
    }
}
