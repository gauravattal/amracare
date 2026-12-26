package in.amracare.ipd;

import in.amracare.audit.AuditLog;
import in.amracare.documents.DischargeSheet;
import in.amracare.documents.DocumentTemplate;
import in.amracare.documents.Documents;
import in.amracare.documents.RenderedDocument;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.identity.StaffNames;
import in.amracare.ipd.DischargeDtos.*;
import in.amracare.shared.Ids;
import in.amracare.shared.IstClock;
import in.amracare.shared.Lang;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.*;

/**
 * DEV-059 the discharge summary and discharge types (handbook 9as, EC-34). The doctor (DISCHARGE_SIGN) saves the
 * summary as versions and signs it once; signing discharges the patient ({@link Admissions#closeStay}). Each type has
 * its own documents. A death also records the patient deceased (every message for them stops at the notification
 * module), cancels their future appointments and stops the family's links. Versions are never changed.
 */
@Service
public class Discharges {
    static final JsonMapper JSON = JsonMapper.builder().build();
    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final Admissions admissions;
    private final Documents documents;
    private final TransactionTemplate tx;
    private final Clock clock;

    Discharges(JdbcClient jdbc, AuditLog audit, Admissions admissions, Documents documents, PlatformTransactionManager txm, Clock clock) {
        this.jdbc = jdbc; this.audit = audit; this.admissions = admissions; this.documents = documents; this.tx = new TransactionTemplate(txm); this.clock = clock;
    }

    /** The documents each type prints. */
    static List<Doc> documentsFor(Type t) {
        return switch (t) {
            case NORMAL -> List.of(Doc.SUMMARY);
            case DAMA -> List.of(Doc.SUMMARY, Doc.DAMA_DECLARATION);
            case ABSCONDED -> List.of(Doc.ABSCONDING_REPORT);
            case DEATH -> List.of(Doc.DEATH_SUMMARY, Doc.CAUSE_OF_DEATH);
        };
    }

    /** What signing needs for each type (field names of {@link Body}). */
    static List<String> needed(Type t) {
        return switch (t) {
            case NORMAL -> List.of("diagnosis", "courseInHospital", "conditionAtDischarge", "advice");
            case DAMA -> List.of("diagnosis", "conditionAtDischarge", "damaReason", "risksExplained", "takenBy", "takenByRelation");
            case ABSCONDED -> List.of("lastSeenAt", "noticedBy", "informed");
            case DEATH -> List.of("diagnosis", "causeImmediate", "causeUnderlying", "mannerOfDeath", "pronouncedBy");
        };
    }

    @Transactional(readOnly = true)
    public Summary get(CurrentUser user, UUID branch, UUID admissionId) {
        if (!Access.can(user, Permission.DISCHARGE_SIGN, branch)) Access.require(user, Permission.PATIENT_READ_CLINICAL, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return summary(branch, admissionId);
    }

    @Transactional
    public Summary draft(CurrentUser user, UUID branch, UUID admissionId, Draft in) {
        Access.require(user, Permission.DISCHARGE_SIGN, branch);
        TenantScope.apply(jdbc, user.tenantId());
        var a = lockOpen(branch, admissionId);
        int seq = expect(admissionId, in.version());
        insert(user, branch, a, seq + 1, in.type(), in.body(), in.dischargedAt(), false);
        audit.record("ipd.discharge_drafted", "admission", admissionId, branch, Map.of("type", in.type().name(), "version", seq + 1));
        return summary(branch, admissionId);
    }

    @Transactional
    public Summary sign(CurrentUser user, UUID branch, UUID admissionId, Sign in) {
        Access.require(user, Permission.DISCHARGE_SIGN, branch);
        TenantScope.apply(jdbc, user.tenantId());
        var a = lockOpen(branch, admissionId);
        int seq = expect(admissionId, in.version());
        Map<String, Object> body = fields(in.body());
        List<String> missing = needed(in.type()).stream().filter(f -> body.get(f) == null || body.get(f).toString().isBlank()).toList();
        if (!missing.isEmpty()) throw new UserError("discharge-incomplete", "Fill in before signing: " + String.join(", ", missing) + ".");
        Instant at = in.dischargedAt().truncatedTo(java.time.temporal.ChronoUnit.MINUTES);   // bed stays are kept to the minute
        if (at.isBefore(a.admittedAt())) throw new UserError("discharge-before-admission", "The time is before the patient was admitted.");
        if (at.isAfter(clock.instant().plus(Duration.ofMinutes(5)))) throw new UserError("discharge-in-future", "The time is in the future.");
        insert(user, branch, a, seq + 1, in.type(), in.body(), at, true);
        admissions.closeStay(user, branch, admissionId, at, in.type());
        if (in.type() == Type.DEATH) recordDeath(user, branch, a, at);
        audit.record("ipd.discharged", "admission", admissionId, branch, Map.of("type", in.type().name(), "at", at.toString(), "version", seq + 1));
        return summary(branch, admissionId);
    }

    /** EC-34: the patient deceased, their future appointments cancelled, the family's links stopped. Messages stop at the notification module. */
    private void recordDeath(CurrentUser user, UUID branch, AdmissionDtos.Admission a, Instant at) {
        jdbc.sql("UPDATE patient SET deceased_at = ?, deceased_admission_id = ? WHERE id = ? AND deceased_at IS NULL")
            .params(Timestamp.from(at), a.id(), a.patientId()).update();
        Timestamp now = Timestamp.from(clock.instant());
        int cancelled = jdbc.sql("""
                UPDATE appointment SET status = 'CANCELLED', cancelled_at = ?, cancelled_by = ?, cancel_reason = 'The patient died'
                 WHERE patient_id = ? AND status = 'BOOKED' AND session_date >= ?""")
            .params(now, user.userId(), a.patientId(), new IstClock(clock).today()).update();
        int links = jdbc.sql("""
                UPDATE family_link SET revoked_at = ?, revoked_by = ? WHERE revoked_at IS NULL
                   AND admission_id IN (SELECT id FROM admission WHERE patient_id = ?)""").params(now, user.userId(), a.patientId()).update();
        audit.record("patient.deceased", "patient", a.patientId(), branch, Map.of("admission", a.number(), "at", at.toString(),
            "appointmentsCancelled", cancelled, "familyLinksStopped", links));
    }

    /** A document of the signed summary, rendered with the template version recorded at signing. Rendering is outside any transaction. */
    public RenderedDocument pdf(CurrentUser user, UUID branch, UUID admissionId, Doc kind, Lang lang) {
        DischargeSheet sheet = tx.execute(s -> sheet(user, branch, admissionId, kind));
        return documents.render(DocumentTemplate.DISCHARGE, versionOf(user, admissionId), lang, sheet);
    }

    @Transactional(readOnly = true)
    public String html(CurrentUser user, UUID branch, UUID admissionId, Doc kind, Lang lang) {
        return documents.previewHtml(DocumentTemplate.DISCHARGE, lang, sheet(user, branch, admissionId, kind));
    }

    // ---------------------------------------------------------------- helpers

    private DischargeSheet sheet(CurrentUser user, UUID branch, UUID admissionId, Doc kind) {
        if (!Access.can(user, Permission.DISCHARGE_SIGN, branch)) Access.require(user, Permission.PATIENT_READ_CLINICAL, branch);
        TenantScope.apply(jdbc, user.tenantId());
        var a = admissions.load(branch, admissionId);
        var v = jdbc.sql("SELECT * FROM discharge_summary_version WHERE admission_id = ? AND signed").param(admissionId)
            .query((rs, n) -> new Object[]{Type.valueOf(rs.getString("discharge_type")), rs.getString("body"), rs.getTimestamp("discharged_at").toInstant(),
                rs.getString("written_by"), rs.getString("written_name"), rs.getTimestamp("written_at").toInstant(), rs.getInt("seq")}).optional()
            .orElseThrow(() -> new UserError("discharge-not-signed", "The discharge summary is not signed yet."));
        Type type = (Type) v[0];
        if (!documentsFor(type).contains(kind)) throw new UserError("discharge-document-not-for-type", "That document is not printed for this kind of discharge.");
        Map<String, String> body = new LinkedHashMap<>();
        JSON.readTree((String) v[1]).properties().forEach(e -> { if (!e.getValue().isNull()) body.put(e.getKey(), e.getValue().asString()); });
        var head = jdbc.sql("""
                SELECT t.name, f.name, t.city, p.full_name, p.mrn, p.sex FROM admission a JOIN tenant t ON t.id = a.tenant_id
                  JOIN facility f ON f.id = a.facility_id JOIN patient p ON p.id = a.patient_id WHERE a.id = ?""").param(admissionId)
            .query((rs, n) -> new String[]{rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6)}).single();
        var signer = jdbc.sql("SELECT full_name, qualification, registration_number FROM doctor WHERE user_id = ? AND active LIMIT 1").param((String) v[3])
            .query((rs, n) -> new DischargeSheet.Signer(rs.getString(1), rs.getString(2), rs.getString(3))).optional()
            .orElse(new DischargeSheet.Signer((String) v[4], null, null));
        String sex = switch (head[5] == null ? "" : head[5]) { case "MALE" -> "M"; case "FEMALE" -> "F"; default -> "O"; };
        String age = a.patientAge() == null ? "" : a.patientAge() + " yrs";
        Instant out = (Instant) v[2];
        var stay = a.currentStay() != null ? a.currentStay() : a.stays().isEmpty() ? null : a.stays().get(a.stays().size() - 1);
        int days = (int) jdbc.sql("""
                SELECT count(*) FROM ipd_charge c WHERE c.admission_id = ? AND c.kind = 'BED' AND c.reverses IS NULL
                   AND NOT EXISTS (SELECT 1 FROM ipd_charge r WHERE r.reverses = c.id)""").param(admissionId).query(Long.class).single().longValue();
        return new DischargeSheet(DischargeSheet.Kind.valueOf(kind.name()), type.name(), (Integer) v[6], new DischargeSheet.Hospital(head[0], head[1], head[2]),
            new DischargeSheet.Patient(head[3], age, sex, head[4]),
            new DischargeSheet.Stay(a.number(), ist(a.admittedAt()), ist(out), stay == null ? "" : stay.wardName(), stay == null ? "" : stay.bedCode(), a.doctorName(), days),
            body, signer, ist((Instant) v[5]));
    }

    private int versionOf(CurrentUser user, UUID admissionId) {
        return tx.execute(s -> {
            TenantScope.apply(jdbc, user.tenantId());
            return jdbc.sql("SELECT template_version FROM discharge_summary_version WHERE admission_id = ? AND signed").param(admissionId).query(Integer.class).single();
        });
    }

    private Summary summary(UUID branch, UUID admissionId) {
        var a = admissions.load(branch, admissionId);
        var latest = jdbc.sql("SELECT * FROM discharge_summary_version WHERE admission_id = ? ORDER BY seq DESC LIMIT 1").param(admissionId)
            .query((rs, n) -> new Object[]{rs.getInt("seq"), Type.valueOf(rs.getString("discharge_type")), JSON.readValue(rs.getString("body"), Body.class),
                rs.getTimestamp("discharged_at") == null ? null : rs.getTimestamp("discharged_at").toInstant(), rs.getBoolean("signed"),
                rs.getString("written_name"), rs.getTimestamp("written_at").toInstant()}).optional().orElse(null);
        boolean deceased = jdbc.sql("SELECT deceased_admission_id = ? FROM patient WHERE id = ?").params(admissionId, a.patientId()).query(Boolean.class).optional().orElse(false);
        if (latest == null) return new Summary(a.id(), a.number(), a.patientName(), a.admittedAt(), 0, null, null, null, false, null, null, List.of(), deceased);
        boolean signed = (Boolean) latest[4];
        Type type = (Type) latest[1];
        List<Document> docs = signed ? documentsFor(type).stream().map(d -> new Document(d, TITLES.get(d))).toList() : List.of();
        return new Summary(a.id(), a.number(), a.patientName(), a.admittedAt(), (Integer) latest[0], type, (Body) latest[2], (Instant) latest[3], signed,
            (String) latest[5], (Instant) latest[6], docs, deceased);
    }

    static final Map<Doc, String> TITLES = Map.of(Doc.SUMMARY, "Discharge summary", Doc.DAMA_DECLARATION, "Declaration: discharge against medical advice",
        Doc.ABSCONDING_REPORT, "Report: left without discharge", Doc.DEATH_SUMMARY, "Death summary", Doc.CAUSE_OF_DEATH, "Cause of death (for Form 4)");

    private AdmissionDtos.Admission lockOpen(UUID branch, UUID admissionId) {
        jdbc.sql("SELECT id FROM admission WHERE id = ? AND facility_id = ? FOR UPDATE").params(admissionId, branch).query(UUID.class).optional()
            .orElseThrow(() -> new UserError("admission-not-found", "That admission was not found."));
        var a = admissions.load(branch, admissionId);
        if (a.status() != AdmissionDtos.AdmissionStatus.ADMITTED) throw new UserError("admission-closed", "This patient has been discharged.");
        return a;
    }

    /** The latest version must be the one the doctor read (two doctors writing at once). */
    private int expect(UUID admissionId, int version) {
        int seq = jdbc.sql("SELECT coalesce(max(seq), 0) FROM discharge_summary_version WHERE admission_id = ?").param(admissionId).query(Integer.class).single();
        if (seq != version) throw new UserError("discharge-changed", "Someone else changed this discharge summary. Look again.");
        return seq;
    }

    private void insert(CurrentUser user, UUID branch, AdmissionDtos.Admission a, int seq, Type type, Body body, Instant at, boolean signed) {
        jdbc.sql("""
            INSERT INTO discharge_summary_version (id, tenant_id, facility_id, admission_id, patient_id, seq, discharge_type, body, discharged_at, signed,
                                                   template_version, written_at, written_by, written_name)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?, ?)""")
            .params(Ids.newId(), user.tenantId(), branch, a.id(), a.patientId(), seq, type.name(), JSON.writeValueAsString(fields(body)),
                at == null ? null : Timestamp.from(at), signed, signed ? DocumentTemplate.DISCHARGE.currentVersion : null,
                Timestamp.from(clock.instant()), user.userId(), StaffNames.of(user)).update();
    }

    /** The body as a map of its non-blank fields, trimmed. */
    @SuppressWarnings("unchecked")
    static Map<String, Object> fields(Body b) {
        Map<String, Object> m = JSON.convertValue(b, Map.class);
        Map<String, Object> out = new LinkedHashMap<>();
        m.forEach((k, v) -> { if (v instanceof String s) { if (!s.isBlank()) out.put(k, s.strip()); } else if (v != null) out.put(k, v); });
        return out;
    }

    private static LocalDateTime ist(Instant i) { return LocalDateTime.ofInstant(i, IstClock.IST); }
}
