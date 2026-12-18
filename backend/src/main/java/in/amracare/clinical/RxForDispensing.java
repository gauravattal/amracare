package in.amracare.clinical;

import in.amracare.clinical.PrescriptionDtos.RxStatus;
import in.amracare.clinical.PrescriptionDtos.RxVersion;
import in.amracare.opd.Schedules;
import in.amracare.opd.TokenQueue;
import in.amracare.patient.PatientRegistry;
import in.amracare.tenancy.TenantScope;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

/**
 * DEV-037: signed prescriptions as the pharmacy needs them (handbook 9t). Only the newest signed version counts (EC-19);
 * the patient's and doctor's names and the doctor's registration number come with it for the Schedule H1 register.
 * No permission checks: the pharmacy module checks DISPENSE before calling.
 */
@Service
public class RxForDispensing {
    public record Item(int line, UUID drugId, String drugName, String form, String strength, List<String> ingredients, BigDecimal dose,
                       String doseUnit, String frequency, Integer durationDays, String route, String timing, String instructions) {}

    public record Rx(UUID prescriptionId, UUID facilityId, int version, Instant signedAt, String reason, UUID patientId, String patientName,
                     String patientNumber, String doctorName, String doctorRegNo, List<Item> items) {}

    private final JdbcClient jdbc;
    private final Prescriptions prescriptions;
    private final Encounters encounters;
    private final PatientRegistry patients;
    private final TokenQueue queue;
    private final Schedules schedules;

    RxForDispensing(JdbcClient jdbc, Prescriptions prescriptions, Encounters encounters, PatientRegistry patients, TokenQueue queue, Schedules schedules) {
        this.jdbc = jdbc; this.prescriptions = prescriptions; this.encounters = encounters; this.patients = patients; this.queue = queue; this.schedules = schedules;
    }

    /** Prescriptions of a branch whose newest signed version was signed in [from, to), newest first (at most 200). */
    public List<UUID> signedBetween(UUID tenant, UUID facility, Instant from, Instant to) {
        TenantScope.apply(jdbc, tenant);
        return jdbc.sql("""
                SELECT p.id FROM prescription p
                  JOIN LATERAL (SELECT written_at FROM prescription_version v WHERE v.prescription_id = p.id AND v.status = 'SIGNED'
                                 ORDER BY v.version DESC LIMIT 1) s ON true
                 WHERE p.facility_id = ? AND s.written_at >= ? AND s.written_at < ? ORDER BY s.written_at DESC LIMIT 200""")
            .params(facility, java.sql.Timestamp.from(from), java.sql.Timestamp.from(to)).query(UUID.class).list();
    }

    /** The newest signed version of a prescription, or empty when it has none. */
    public Optional<Rx> latestSigned(UUID tenant, UUID prescriptionId) {
        TenantScope.apply(jdbc, tenant);
        var row = jdbc.sql("SELECT encounter_id, facility_id FROM prescription WHERE id = ?").param(prescriptionId)
            .query((rs, n) -> new UUID[]{rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)}).optional();
        if (row.isEmpty()) return Optional.empty();
        RxVersion v = prescriptions.versions(prescriptionId).stream().filter(x -> x.status() == RxStatus.SIGNED)
            .max(Comparator.comparingInt(RxVersion::version)).orElse(null);
        if (v == null) return Optional.empty();
        var head = encounters.head(row.get()[0]);
        var facts = patients.clinicalFacts(tenant, head.patientId()).orElseThrow();
        String doctorName = head.doctorName(), regNo = null;
        if (head.sessionKey() != null) {
            var lineup = queue.lineup(tenant, head.sessionKey()).orElse(null);
            if (lineup != null) {
                var card = schedules.doctorCard(tenant, lineup.session().doctorId()).orElse(null);
                if (card != null) { doctorName = card.fullName(); regNo = card.registrationNumber(); }
            }
        }
        TenantScope.apply(jdbc, tenant);
        var items = v.items().stream().map(i -> new Item(i.line(), i.drugId(), i.drugName(), i.form(), i.strength(), i.ingredients(), i.dose(),
            i.doseUnit().name(), i.frequency().name(), i.durationDays(), i.route().name(), i.timing().name(), i.instructions())).toList();
        return Optional.of(new Rx(prescriptionId, row.get()[1], v.version(), v.writtenAt(), v.reason(), head.patientId(), facts.fullName(),
            facts.number(), doctorName == null ? v.writtenByName() : doctorName, regNo, items));
    }
}
