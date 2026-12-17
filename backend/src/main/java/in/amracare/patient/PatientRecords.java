package in.amracare.patient;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * EC-01 in the patient app: every record, in every AmraCare hospital, that carries the mobile number the patient
 * proved with a one-time code. Uses the V8 policies patient_by_verified_phone / tenant_of_verified_phone, which open
 * only rows with exactly that number, only for reading, only in this transaction.
 */
@Service
public class PatientRecords {
    public record PhoneRecord(UUID id, String fullName, String number, String hospital) {}

    private final JdbcClient jdbc;
    PatientRecords(JdbcClient jdbc) { this.jdbc = jdbc; }

    /** phone must come from a verified patient token (PatientClaims), never from a request. */
    @Transactional(readOnly = true)
    public List<PhoneRecord> forVerifiedPhone(String verifiedPhone) {
        jdbc.sql("SELECT set_config('app.patient_phone', ?, true)").param(verifiedPhone).query(String.class).single();
        return jdbc.sql("""
            SELECT p.id, p.full_name, p.mrn, t.name
              FROM patient p JOIN tenant t ON t.id = p.tenant_id
             WHERE p.phone = ? AND p.merged_into IS NULL
             ORDER BY t.name, p.birth_date NULLS LAST, p.full_name""")
            .param(verifiedPhone)
            .query((rs, n) -> new PhoneRecord(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4)))
            .list();
    }
}
