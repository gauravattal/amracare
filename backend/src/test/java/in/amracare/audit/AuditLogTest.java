package in.amracare.audit;

import in.amracare.identity.*;
import org.junit.jupiter.api.Test;

import java.util.*;
import static org.assertj.core.api.Assertions.*;

class AuditLogTest {
    static final UUID TENANT = UUID.randomUUID(), FACILITY = UUID.randomUUID();

    @Test void recordsTheSignedInUserAndTheirRoles() {
        var sink = new ClinicalReadAspectTest.MemorySink();
        var user = new CurrentUser("rec-1", TENANT, Set.of(FACILITY), Set.of(Role.RECEPTION, Role.BILLING));
        var id = UUID.randomUUID();
        new AuditLog(sink, () -> Optional.of(user)).record("patient.registered", "patient", id, FACILITY, Map.of("mrn", "A-1"));
        assertThat(sink.rows).singleElement().isInstanceOfSatisfying(AuditEntry.class, e -> {
            assertThat(e.actorRoles()).containsExactly("billing", "reception");
            assertThat(e.entityId()).isEqualTo(id);
            assertThat(e.details()).containsEntry("mrn", "A-1");
        });
    }

    @Test void refusesWithoutUserAndJobsUseRecordSystem() {
        var sink = new ClinicalReadAspectTest.MemorySink();
        var log = new AuditLog(sink, Optional::empty);
        assertThatThrownBy(() -> log.record("x", "y", null, null, Map.of())).isInstanceOf(IllegalStateException.class);
        log.recordSystem(TENANT, "stock-expiry", "batch.expired", "stock_batch", UUID.randomUUID(), Map.of());
        assertThat(((AuditEntry) sink.rows.get(0)).actorId()).isEqualTo("system:stock-expiry");
    }
}
