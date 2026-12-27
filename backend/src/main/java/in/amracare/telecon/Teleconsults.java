package in.amracare.telecon;

import in.amracare.audit.AuditLog;
import in.amracare.identity.*;
import in.amracare.shared.Ids;
import in.amracare.shared.UserError;
import in.amracare.telecon.TeleDtos.*;
import in.amracare.tenancy.TenantScope;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * DEV-095 (handbook 9bk), Telemedicine Practice Guidelines 2020: only a doctor on the hospital's list with a
 * registration number (CONSULT_WRITE, linked through the staff list or the doctor's login) starts one; the patient's
 * identity check and consent are recorded at the start (consent is implied only when the patient started it); the
 * end records complaint, findings, advice and the outcome. Insert-only; every open is in the patient's access log.
 */
@Service
public class Teleconsults {
    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final Clock clock;

    Teleconsults(JdbcClient jdbc, AuditLog audit, Clock clock) { this.jdbc = jdbc; this.audit = audit; this.clock = clock; }

    @Transactional
    public Teleconsult start(CurrentUser user, UUID branch, Start in) {
        Access.require(user, Permission.CONSULT_WRITE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        record D(UUID id, String name, String reg) {}
        var d = jdbc.sql("""
                SELECT d.id, d.full_name, d.registration_number FROM doctor d
                 WHERE d.active AND (d.user_id = ? OR d.id = (SELECT s.doctor_id FROM staff_member s WHERE s.user_id = ?)) LIMIT 1""")
            .params(user.userId(), user.userId()).query((rs, n) -> new D(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3))).optional()
            .orElseThrow(() -> new UserError("not-a-listed-doctor", "Only a doctor on the hospital's list can give a teleconsultation. Ask the admin to link your login to your doctor record."));
        if (d.reg() == null || d.reg().strip().length() < 3)
            throw new UserError("doctor-registration-missing", "Your medical council registration number is not on your doctor record. The guidelines need it on every teleconsultation.");
        if (jdbc.sql("SELECT count(*) FROM patient WHERE id = ? AND merged_into IS NULL").param(in.patientId()).query(Long.class).single() == 0)
            throw new UserError("patient-not-found", "That patient record was not found.");
        boolean explicit = in.initiatedBy() != Initiator.PATIENT;
        if (explicit && !Boolean.TRUE.equals(in.consentGiven()))
            throw new UserError("consent-needed", "When the doctor, a caregiver or a health worker starts it, the patient's consent must be asked and recorded first.");
        String caregiver = blank(in.caregiverName());
        if ((in.initiatedBy() == Initiator.CAREGIVER || in.identity() == Identity.CAREGIVER_VOUCHES) && caregiver == null)
            throw new UserError("caregiver-name-needed", "Write the caregiver's name.");
        if (in.identity() != Identity.KNOWN_PATIENT && blank(in.identityNote()) == null)
            throw new UserError("identity-note-needed", "Write what was checked: the name, age and address given, or the ID seen.");
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO teleconsult (id, tenant_id, facility_id, patient_id, doctor_id, doctor_name, doctor_registration, mode, initiated_by, first_consult,
                                         identity_method, identity_note, consent, consent_note, caregiver_name, started_at, started_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
            .params(id, user.tenantId(), branch, in.patientId(), d.id(), d.name(), d.reg().strip(), in.mode().name(), in.initiatedBy().name(), in.firstConsult(),
                in.identity().name(), blank(in.identityNote()), explicit ? "EXPLICIT" : "IMPLIED", blank(in.consentNote()), caregiver,
                Timestamp.from(clock.instant()), user.userId()).update();
        audit.record("teleconsult.started", "teleconsult", id, branch, Map.of("patient", in.patientId().toString(), "mode", in.mode().name(),
            "consent", explicit ? "EXPLICIT" : "IMPLIED", "identity", in.identity().name()));
        return view(id);
    }

    @Transactional
    public Teleconsult end(CurrentUser user, UUID branch, UUID id, End in) {
        Access.require(user, Permission.CONSULT_WRITE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        var t = view(id);
        if (!t.doctorName().equals(jdbc.sql("SELECT doctor_name FROM teleconsult WHERE id = ? AND started_by = ?").params(id, user.userId())
                .query(String.class).optional().orElse(null)))
            throw new UserError("not-your-teleconsult", "Only the doctor who started this teleconsultation can write its record.");
        try {
            jdbc.sql("""
                    INSERT INTO teleconsult_end (teleconsult_id, tenant_id, ended_at, complaint, findings, advice, outcome, follow_up, ended_by)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(id, user.tenantId(), Timestamp.from(clock.instant()), blank(in.complaint()), blank(in.findings()), in.advice().strip(),
                    in.outcome().name(), blank(in.followUp()), user.userId()).update();
        } catch (DuplicateKeyException e) {
            throw new UserError("teleconsult-ended", "This teleconsultation is already ended and its record saved.");
        }
        audit.record("teleconsult.ended", "teleconsult", id, branch, Map.of("outcome", in.outcome().name()));
        return view(id);
    }

    /** Today's and recent teleconsultations at the branch (30 days), newest first. */
    @Transactional(readOnly = true)
    public List<Teleconsult> recent(CurrentUser user, UUID branch) {
        Access.require(user, Permission.CONSULT_WRITE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return jdbc.sql("SELECT id FROM teleconsult WHERE facility_id = ? AND started_at >= ? ORDER BY started_at DESC LIMIT 200")
            .params(branch, Timestamp.from(clock.instant().minus(Duration.ofDays(30)))).query(UUID.class).list().stream().map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public Teleconsult get(CurrentUser user, UUID branch, UUID id) {
        if (!Access.can(user, Permission.CONSULT_WRITE, branch)) Access.require(user, Permission.PATIENT_READ_CLINICAL, branch);
        TenantScope.apply(jdbc, user.tenantId());
        var t = view(id);
        audit.recordRead(t.patientId(), branch, "teleconsultation", "treatment");
        return t;
    }

    Teleconsult view(UUID id) {
        return jdbc.sql("""
                SELECT t.*, p.full_name, p.mrn, e.ended_at, e.complaint, e.findings, e.advice, e.outcome, e.follow_up
                  FROM teleconsult t JOIN patient p ON p.id = t.patient_id LEFT JOIN teleconsult_end e ON e.teleconsult_id = t.id WHERE t.id = ?""").param(id)
            .query((rs, n) -> {
                Instant started = rs.getTimestamp("started_at").toInstant();
                Instant ended = rs.getTimestamp("ended_at") == null ? null : rs.getTimestamp("ended_at").toInstant();
                return new Teleconsult(id, rs.getObject("patient_id", UUID.class), rs.getString("full_name"), rs.getString("mrn"), rs.getString("doctor_name"),
                    rs.getString("doctor_registration"), Mode.valueOf(rs.getString("mode")), Initiator.valueOf(rs.getString("initiated_by")), rs.getBoolean("first_consult"),
                    Identity.valueOf(rs.getString("identity_method")), rs.getString("identity_note"), Consent.valueOf(rs.getString("consent")),
                    rs.getString("consent_note"), rs.getString("caregiver_name"), started, ended,
                    ended == null ? null : (int) Math.max(1, Duration.between(started, ended).toMinutes()), rs.getString("complaint"), rs.getString("findings"),
                    rs.getString("advice"), rs.getString("outcome") == null ? null : Outcome.valueOf(rs.getString("outcome")), rs.getString("follow_up"));
            }).optional().orElseThrow(() -> new UserError("teleconsult-not-found", "That teleconsultation was not found."));
    }

    private static String blank(String s) { return s == null || s.isBlank() ? null : s.strip(); }
}
