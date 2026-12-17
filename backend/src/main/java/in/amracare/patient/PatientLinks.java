package in.amracare.patient;

import in.amracare.audit.AuditLog;
import in.amracare.identity.CurrentUser;
import in.amracare.patient.PatientDtos.*;
import in.amracare.patient.PatientTypes.*;
import in.amracare.shared.Ids;
import in.amracare.shared.IndianMobile;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;

/**
 * DEV-023 guardian and family links (EC-07). Handbook 9g.
 * <ul>
 *   <li>A patient <b>needs a guardian</b> while under 18 or marked {@code lacks_capacity}; unknown emergency patients
 *       are treated in an emergency without one.</li>
 *   <li>A <b>guardian link</b> may be made only for such a patient, to an adult. It lets the guardian decide and consent
 *       for the patient ({@link #whoDecides}) and, once the guardian's consent is recorded with an identity check,
 *       open the patient's records in the app with the link's mobile number ({@link PatientRecords}).</li>
 *   <li>A <b>family link</b> (not guardian) only records the relation; it gives no access.</li>
 *   <li>Links are ended with a reason, never deleted. Everything is audited.</li>
 * </ul>
 * Permissions are checked by the caller: reading PATIENT_READ, changing PATIENT_REGISTER.
 */
@Service
public class PatientLinks {
    static final int ADULT_AGE = 18;
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    private final JdbcClient jdbc;
    private final AuditLog audit;

    PatientLinks(JdbcClient jdbc, AuditLog audit) { this.jdbc = jdbc; this.audit = audit; }

    // ---------------------------------------------------------------- reading

    @Transactional(readOnly = true)
    public List<PatientLink> list(CurrentUser user, UUID patientId, boolean includeEnded) {
        TenantScope.apply(jdbc, user.tenantId());
        Person p = person(patientId).orElseThrow(PatientLinks::patientNotFound);
        return listInScope(p, includeEnded);
    }

    /**
     * Who decides and consents for the patient now (for treatment consent, data sharing…): the patient alone when
     * they decide for themselves, else the active guardian links with recorded consent. An empty list for a patient
     * who needs a guardian means nobody can consent yet; emergency care does not wait for that.
     */
    @Transactional(readOnly = true)
    public Decider whoDecides(UUID tenantId, UUID patientId) {
        TenantScope.apply(jdbc, tenantId);
        Person p = person(patientId).orElseThrow(PatientLinks::patientNotFound);
        if (!p.needsGuardian(today())) return new Decider(true, List.of());
        return new Decider(false, listInScope(p, false).stream()
            .filter(l -> !l.reverse() && l.guardian() && l.consentMethod() != null).toList());
    }

    /** self = the patient decides; otherwise guardians are those who may. */
    public record Decider(boolean self, List<PatientLink> guardians) {}

    // ---------------------------------------------------------------- changes

    @Transactional
    public PatientLink add(CurrentUser user, UUID facility, UUID patientId, NewLink in) {
        TenantScope.apply(jdbc, user.tenantId());
        return addInScope(user, facility, patientId, in);
    }

    /** For PatientRegistry.register, inside its transaction and tenant scope. */
    PatientLink addInScope(CurrentUser user, UUID facility, UUID patientId, NewLink in) {
        LocalDate today = today();
        Person p = person(patientId).orElseThrow(PatientLinks::patientNotFound);
        if (p.mergedInto() != null) throw new UserError("patient-merged", "This record was merged into another; link people to that one.");
        boolean guardian = PatientDtos.yes(in.guardian());
        if (guardian && !p.needsGuardian(today))
            throw new UserError("guardian-not-needed",
                "This patient decides for themselves. A guardian can be linked only for a child or a patient who cannot decide.");

        Person other = null;
        if (in.relatedPatientId() != null) {
            other = person(in.relatedPatientId()).orElseThrow(PatientLinks::patientNotFound);
            if (other.id().equals(p.id())) throw new UserError("link-to-itself", "A patient cannot be linked to themselves.");
            if (other.mergedInto() != null) throw new UserError("related-merged", "That record was merged into another; choose that one.");
            if (alreadyLinked(p.id(), other.id())) throw new UserError("already-linked", "These two records are already linked.");
            if (guardian && (other.needsGuardian(today) || other.unknown()))
                throw new UserError("guardian-must-be-adult", "A guardian must be an adult who decides for themselves.");
        } else if (PatientRegistry.blank(in.name())) {
            throw new UserError("link-person-required", "Choose a registered patient or enter the person's name.");
        }
        String name = other != null ? other.fullName() : PatientRegistry.clean(in.name());
        String phone = phone(in.phone());
        if (phone == null && other != null) phone = other.phone();

        if (in.consentMethod() != null && !guardian)
            throw new UserError("consent-only-for-guardian", "Consent is recorded only for a guardian.");
        boolean consentNow = in.consentMethod() != null;
        if (consentNow && !PatientDtos.yes(in.identityChecked()))
            throw new UserError("identity-not-checked", "Check an identity document showing the guardian is an adult before recording consent.");

        UUID id = Ids.newId();
        jdbc.sql("""
            INSERT INTO patient_link (id, tenant_id, patient_id, related_patient_id, name, phone, relation, guardian,
                                      consent_method, identity_checked, consent_at, consent_by, note, created_by)
            VALUES (:id, :tenant, :patient, :related, :name, :phone, :relation, :guardian, :method, :checked,
                    CASE WHEN :consent THEN now() END, CASE WHEN :consent THEN :user END, :note, :user)""")
            .param("id", id).param("tenant", user.tenantId()).param("patient", p.id())
            .param("related", other == null ? null : other.id()).param("name", name).param("phone", phone)
            .param("relation", in.relation().name()).param("guardian", guardian)
            .param("method", consentNow ? in.consentMethod().name() : null).param("checked", consentNow)
            .param("consent", consentNow).param("user", user.userId())
            .param("note", PatientRegistry.blank(in.note()) ? null : PatientRegistry.clean(in.note()))
            .update();
        var details = new LinkedHashMap<String, Object>();
        details.put("link", id.toString()); details.put("relation", in.relation().name()); details.put("guardian", guardian);
        details.put("related", other == null ? "name-only" : other.id().toString());
        if (consentNow) details.put("consent", in.consentMethod().name());
        audit.record("patient.link.added", "patient", p.id(), facility, details);
        return link(id, p.id()).orElseThrow();
    }

    /** Record a guardian's consent on an existing guardian link (after the guardian came in with an ID, say). */
    @Transactional
    public PatientLink recordConsent(CurrentUser user, UUID facility, UUID patientId, UUID linkId, ConsentRecord in) {
        TenantScope.apply(jdbc, user.tenantId());
        LinkRow l = linkRow(linkId, patientId);
        if (l.endedAt() != null) throw new UserError("link-ended", "This link has ended.");
        if (!l.guardian()) throw new UserError("consent-only-for-guardian", "Consent is recorded only for a guardian.");
        if (!PatientDtos.yes(in.identityChecked()))
            throw new UserError("identity-not-checked", "Check an identity document showing the guardian is an adult before recording consent.");
        jdbc.sql("""
            UPDATE patient_link SET consent_method = ?, identity_checked = true, consent_at = now(), consent_by = ?,
                   version = version + 1 WHERE id = ?""")
            .params(in.method().name(), user.userId(), linkId).update();
        audit.record("patient.link.consent", "patient", patientId, facility,
            Map.of("link", linkId.toString(), "consent", in.method().name()));
        return link(linkId, patientId).orElseThrow();
    }

    @Transactional
    public PatientLink end(CurrentUser user, UUID facility, UUID patientId, UUID linkId, EndLink in) {
        TenantScope.apply(jdbc, user.tenantId());
        LinkRow l = linkRow(linkId, patientId);
        if (l.endedAt() != null) throw new UserError("link-ended", "This link has already ended.");
        jdbc.sql("UPDATE patient_link SET ended_at = now(), ended_by = ?, end_reason = ?, version = version + 1 WHERE id = ?")
            .params(user.userId(), PatientRegistry.clean(in.reason()), linkId).update();
        audit.record("patient.link.ended", "patient", l.patientId(), facility,
            Map.of("link", linkId.toString(), "guardian", l.guardian(), "reason", PatientRegistry.clean(in.reason())));
        return link(linkId, patientId).orElseThrow();
    }

    // ---------------------------------------------------------------- helpers

    /** The facts about a patient these rules need. */
    record Person(UUID id, String fullName, String number, String phone, LocalDate birthDate, boolean lacksCapacity,
                  boolean unknown, UUID mergedInto) {
        boolean minor(LocalDate today) { return birthDate != null && birthDate.isAfter(today.minusYears(ADULT_AGE)); }
        boolean needsGuardian(LocalDate today) { return !unknown && (lacksCapacity || minor(today)); }
    }

    record LinkRow(UUID id, UUID patientId, UUID relatedPatientId, boolean guardian, Instant endedAt) {}

    static LocalDate today() { return LocalDate.now(IST); }

    private Optional<Person> person(UUID id) {
        return jdbc.sql("SELECT id, full_name, mrn, phone, birth_date, lacks_capacity, unknown, merged_into FROM patient WHERE id = ?")
            .param(id)
            .query((rs, n) -> new Person(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4),
                rs.getObject(5, LocalDate.class), rs.getBoolean(6), rs.getBoolean(7), rs.getObject(8, UUID.class)))
            .optional();
    }

    private boolean alreadyLinked(UUID a, UUID b) {
        return jdbc.sql("""
            SELECT count(*) FROM patient_link WHERE ended_at IS NULL
               AND ((patient_id = ? AND related_patient_id = ?) OR (patient_id = ? AND related_patient_id = ?))""")
            .params(a, b, b, a).query(Integer.class).single() > 0;
    }

    /** The link must belong to the patient in the path (made on it, or naming it as the related person). */
    private LinkRow linkRow(UUID linkId, UUID patientId) {
        return jdbc.sql("SELECT id, patient_id, related_patient_id, guardian, ended_at FROM patient_link WHERE id = ?")
            .param(linkId)
            .query((rs, n) -> new LinkRow(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class),
                rs.getBoolean(4), rs.getTimestamp(5) == null ? null : rs.getTimestamp(5).toInstant()))
            .optional()
            .filter(l -> l.patientId().equals(patientId) || patientId.equals(l.relatedPatientId()))
            .orElseThrow(() -> new UserError("link-not-found", "That link was not found on this patient."));
    }

    private static final String SELECT = """
        SELECT l.*, p.birth_date, p.lacks_capacity, p.unknown,
               r.mrn AS related_mrn, p.full_name AS owner_name, p.mrn AS owner_mrn, p.phone AS owner_phone
          FROM patient_link l
          JOIN patient p ON p.id = l.patient_id
          LEFT JOIN patient r ON r.id = l.related_patient_id
        """;

    private Optional<PatientLink> link(UUID linkId, UUID asSeenFrom) {
        return jdbc.sql(SELECT + " WHERE l.id = ?").param(linkId).query((rs, n) -> map(rs, asSeenFrom, today())).optional();
    }

    List<PatientLink> listInScope(Person p, boolean includeEnded) {
        return jdbc.sql(SELECT + """
             WHERE (l.patient_id = :id OR l.related_patient_id = :id) AND (:all OR l.ended_at IS NULL)
             ORDER BY l.ended_at NULLS FIRST, l.guardian DESC, l.created_at""")
            .param("id", p.id()).param("all", includeEnded)
            .query((rs, n) -> map(rs, p.id(), today())).list();
    }

    /** One row seen from asSeenFrom: from the other side, the person shown is the record the link was made on. */
    private static PatientLink map(ResultSet rs, UUID asSeenFrom, LocalDate today) throws SQLException {
        UUID patientId = rs.getObject("patient_id", UUID.class);
        boolean reverse = !patientId.equals(asSeenFrom);
        Relation relation = Relation.valueOf(rs.getString("relation"));
        String method = rs.getString("consent_method");
        boolean guardian = rs.getBoolean("guardian");
        Timestamp ended = rs.getTimestamp("ended_at");
        Timestamp consentAt = rs.getTimestamp("consent_at");
        Person patient = new Person(patientId, null, null, null, rs.getObject("birth_date", LocalDate.class),
            rs.getBoolean("lacks_capacity"), rs.getBoolean("unknown"), null);
        boolean appAccess = guardian && ended == null && method != null && rs.getBoolean("identity_checked")
            && rs.getString("phone") != null && patient.needsGuardian(today);
        return new PatientLink(
            rs.getObject("id", UUID.class), patientId,
            reverse ? patientId : rs.getObject("related_patient_id", UUID.class),
            reverse ? rs.getString("owner_mrn") : rs.getString("related_mrn"),
            reverse ? rs.getString("owner_name") : rs.getString("name"),
            reverse ? rs.getString("owner_phone") : rs.getString("phone"),
            reverse ? relation.inverse() : relation, reverse, guardian,
            method == null ? null : ConsentMethod.valueOf(method), rs.getBoolean("identity_checked"),
            consentAt == null ? null : consentAt.toInstant(), appAccess, rs.getString("note"),
            rs.getTimestamp("created_at").toInstant(), ended == null ? null : ended.toInstant(),
            rs.getString("end_reason"), rs.getInt("version"));
    }

    private static String phone(String raw) {
        if (PatientRegistry.blank(raw)) return null;
        return IndianMobile.parse(raw).map(IndianMobile::e164)
            .orElseThrow(() -> new UserError("phone-invalid", "That is not an Indian mobile number."));
    }

    private static UserError patientNotFound() { return new UserError("patient-not-found", "That patient record was not found."); }

}
