package in.amracare.audit;

import in.amracare.shared.Ids;
import in.amracare.tenancy.TenantScope;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes to audit_event / access_log as the app role.
 * Propagation.MANDATORY for changes: the audit row commits or rolls back with the change it describes.
 * Propagation.REQUIRES_NEW for reads: a read is logged even if the request later fails.
 */
@Component
class JdbcAuditSink implements AuditSink {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final JdbcClient jdbc;

    JdbcAuditSink(JdbcClient jdbc) { this.jdbc = jdbc; }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void write(AuditEntry e) {
        TenantScope.apply(jdbc, e.tenantId());
        jdbc.sql("""
                INSERT INTO audit_event (id, tenant_id, facility_id, actor_id, actor_roles, action, entity_type, entity_id, details, request_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?)""")
            .params(Ids.newId(), e.tenantId(), e.facilityId(), e.actorId(), e.actorRoles().toArray(String[]::new),
                    e.action(), e.entityType(), e.entityId(), JSON.writeValueAsString(e.details()), e.requestId())
            .update();
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void writeKept(AuditEntry e) { write(e); }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void write(AccessEntry e) {
        TenantScope.apply(jdbc, e.tenantId());
        jdbc.sql("""
                INSERT INTO access_log (id, tenant_id, facility_id, actor_id, actor_roles, patient_id, resource, purpose, request_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""")
            .params(Ids.newId(), e.tenantId(), e.facilityId(), e.actorId(), e.actorRoles().toArray(String[]::new),
                    e.patientId(), e.resource(), e.purpose(), e.requestId())
            .update();
    }
}
