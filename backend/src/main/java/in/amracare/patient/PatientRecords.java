package in.amracare.patient;

import in.amracare.patient.PatientTypes.AppAccess;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * The records a patient-app user may open, in every AmraCare hospital (EC-01, EC-07):
 * <ul>
 *   <li>{@code SELF}: records carrying the verified mobile number of patients who decide for themselves (18 or older,
 *       not marked lacks_capacity). Family members who share a phone each appear.</li>
 *   <li>{@code GUARDIAN}: records of children and patients who cannot decide, through an active guardian link with that
 *       mobile number, recorded consent and an identity check. A child's record carrying the parent's phone is
 *       <b>not</b> enough: proxy access is limited to linked people.</li>
 * </ul>
 * The V9 policies (patient_by_verified_phone, patient_by_guardian_phone…) open exactly these rows, only for reading,
 * only in this transaction; the query repeats the rules so the answer does not depend on policies alone.
 */
@Service
public class PatientRecords {
    public record PhoneRecord(UUID id, String fullName, String number, String hospital, AppAccess access) {}
    /** DEV-045: the hospital of a record the phone may open, the patient's language and branch. */
    public record RecordHome(UUID tenantId, String language, UUID facilityId) {}

    private static final String TODAY = "(now() AT TIME ZONE 'Asia/Kolkata')::date";
    private static final String ADULT = "(p.birth_date IS NULL OR p.birth_date <= " + TODAY + " - interval '18 years')";

    private final JdbcClient jdbc;
    PatientRecords(JdbcClient jdbc) { this.jdbc = jdbc; }

    /** phone must come from a verified patient token (PatientClaims), never from a request. */
    @Transactional(readOnly = true)
    public List<PhoneRecord> forVerifiedPhone(String verifiedPhone) {
        jdbc.sql("SELECT set_config('app.patient_phone', ?, true)").param(verifiedPhone).query(String.class).single();
        return jdbc.sql("""
            SELECT p.id, p.full_name, p.mrn, t.name, 'SELF' AS access, p.birth_date
              FROM patient p JOIN tenant t ON t.id = p.tenant_id
             WHERE p.phone = :phone AND p.merged_into IS NULL AND NOT p.lacks_capacity AND %s
            UNION
            SELECT p.id, p.full_name, p.mrn, t.name, 'GUARDIAN', p.birth_date
              FROM patient_link l JOIN patient p ON p.id = l.patient_id JOIN tenant t ON t.id = p.tenant_id
             WHERE l.phone = :phone AND l.guardian AND l.ended_at IS NULL AND l.consent_method IS NOT NULL
               AND l.identity_checked AND p.merged_into IS NULL AND NOT p.unknown AND (p.lacks_capacity OR NOT %s)
             ORDER BY 4, 5 DESC, 6 NULLS LAST, 2""".formatted(ADULT, ADULT))
            .param("phone", verifiedPhone)
            .query((rs, n) -> new PhoneRecord(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4),
                AppAccess.valueOf(rs.getString(5))))
            .list();
    }

    /**
     * DEV-045: the hospital a record belongs to, only if the verified phone may open it (same rules as
     * forVerifiedPhone). phone must come from a verified patient token.
     */
    @Transactional(readOnly = true)
    public java.util.Optional<RecordHome> tenantOf(String verifiedPhone, UUID patientId) {
        if (forVerifiedPhone(verifiedPhone).stream().noneMatch(r -> r.id().equals(patientId))) return java.util.Optional.empty();
        jdbc.sql("SELECT set_config('app.patient_phone', ?, true)").param(verifiedPhone).query(String.class).single();
        return jdbc.sql("SELECT tenant_id, preferred_language, registered_facility_id FROM patient WHERE id = ?").param(patientId)
            .query((rs, n) -> new RecordHome(rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, UUID.class))).optional();
    }
}
