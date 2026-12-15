package in.amracare.audit;

import in.amracare.identity.*;
import org.junit.jupiter.api.Test;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;

import java.util.*;
import static org.assertj.core.api.Assertions.*;

/** DEV-008 done-when: opening a chart writes one access row. */
class ClinicalReadAspectTest {
    static final UUID TENANT = UUID.randomUUID(), FACILITY = UUID.randomUUID(), PATIENT = UUID.randomUUID();

    static class MemorySink implements AuditSink {
        final List<Object> rows = new ArrayList<>();
        public void write(AuditEntry e) { rows.add(e); }
        public void write(AccessEntry e) { rows.add(e); }
    }

    public static class Charts {
        @ClinicalRead(resource = "consultation")
        public String open(@ClinicalRead.PatientId UUID patient, @ClinicalRead.FacilityId UUID facility) { return "notes"; }
        @ClinicalRead(resource = "prescription")
        public String broken(@ClinicalRead.PatientId UUID patient) { throw new IllegalArgumentException("not found"); }
        @ClinicalRead(resource = "lab-result")
        public String noPatient(UUID somethingElse) { return "x"; }
    }

    static Charts proxy(AuditSink sink, Optional<CurrentUser> user) {
        var f = new AspectJProxyFactory(new Charts());
        f.setProxyTargetClass(true);
        f.addAspect(new ClinicalReadAspect(sink, () -> user));
        return f.getProxy();
    }

    static Optional<CurrentUser> doctor() {
        return Optional.of(new CurrentUser("dr-1", TENANT, Set.of(FACILITY), Set.of(Role.DOCTOR)));
    }

    @Test void openingAChartWritesOneAccessRow() {
        var sink = new MemorySink();
        assertThat(proxy(sink, doctor()).open(PATIENT, FACILITY)).isEqualTo("notes");
        assertThat(sink.rows).singleElement().isInstanceOfSatisfying(AccessEntry.class, e -> {
            assertThat(e.patientId()).isEqualTo(PATIENT);
            assertThat(e.facilityId()).isEqualTo(FACILITY);
            assertThat(e.tenantId()).isEqualTo(TENANT);
            assertThat(e.actorId()).isEqualTo("dr-1");
            assertThat(e.actorRoles()).containsExactly("doctor");
            assertThat(e.resource()).isEqualTo("consultation");
            assertThat(e.purpose()).isEqualTo("treatment");
        });
    }

    @Test void aFailedReadIsNotLogged() {
        var sink = new MemorySink();
        assertThatThrownBy(() -> proxy(sink, doctor()).broken(PATIENT)).isInstanceOf(IllegalArgumentException.class);
        assertThat(sink.rows).isEmpty();
    }

    @Test void refusedWithoutSignedInUser() {
        var sink = new MemorySink();
        assertThatThrownBy(() -> proxy(sink, Optional.empty()).open(PATIENT, FACILITY)).isInstanceOf(IllegalStateException.class);
        assertThat(sink.rows).isEmpty();
    }

    @Test void refusedWhenMethodHasNoPatientId() {
        assertThatThrownBy(() -> proxy(new MemorySink(), doctor()).noPatient(UUID.randomUUID()))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("@PatientId");
    }
}
