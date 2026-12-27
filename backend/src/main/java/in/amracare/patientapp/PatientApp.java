package in.amracare.patientapp;

import in.amracare.audit.AuditLog;
import in.amracare.billing.PatientAppBills;
import in.amracare.billing.Payments;
import in.amracare.identity.PatientUser;
import in.amracare.patient.PatientRecords;
import in.amracare.patientapp.AppDtos.*;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/**
 * DEV-090 (handbook 9bg): what the patient app shows for one record the verified phone may open
 * ({@link PatientRecords#tenantOf}: the patient themself, or a guardian with consent). Read with the record's
 * hospital applied, so row-level security still holds. Only what the doctor has signed: the signed note's complaint,
 * diagnosis, advice and follow-up (not the examination or history), the prescription in force, lab reports once a
 * doctor has seen them. Bills are final or cancelled ones; a due bill can be paid by UPI.
 */
@Service
public class PatientApp {
    private final JdbcClient jdbc;
    private final PatientRecords records;
    private final PatientAppBills bills;
    private final Payments payments;
    private final AuditLog audit;
    private final TransactionTemplate tx;

    PatientApp(JdbcClient jdbc, PatientRecords records, PatientAppBills bills, Payments payments, AuditLog audit, PlatformTransactionManager txm) {
        this.jdbc = jdbc; this.records = records; this.bills = bills; this.payments = payments; this.audit = audit; this.tx = new TransactionTemplate(txm);
    }

    private UUID tenantFor(PatientUser u, UUID patient) {
        return records.tenantOf(u.phone(), patient).orElseThrow(() -> new UserError("patient-not-found", "This record is not open to your mobile number.")).tenantId();
    }
    private <T> T read(PatientUser u, UUID patient, java.util.function.Function<UUID, T> f) {
        UUID tenant = tenantFor(u, patient);
        return tx.execute(s -> { TenantScope.apply(jdbc, tenant); return f.apply(tenant); });
    }

    // ---------------------------------------------------------------- visits

    public List<Visit> visits(PatientUser u, UUID patient) {
        return read(u, patient, t -> jdbc.sql("SELECT id FROM encounter WHERE patient_id = ? ORDER BY care_started_at DESC LIMIT 100").param(patient)
            .query(UUID.class).list().stream().map(this::visit).toList());
    }

    public VisitDetail visit(PatientUser u, UUID patient, UUID encounter) {
        return read(u, patient, t -> {
            if (jdbc.sql("SELECT count(*) FROM encounter WHERE id = ? AND patient_id = ?").params(encounter, patient).query(Long.class).single() == 0)
                throw new UserError("visit-not-found", "That visit is not on this record.");
            return new VisitDetail(visit(encounter), note(encounter), prescription(encounter), tests(encounter), vitals(encounter));
        });
    }

    private Visit visit(UUID e) {
        return jdbc.sql("""
                SELECT e.id, t.name, f.name, e.doctor_name, e.care_started_at,
                       (SELECT n.diagnosis FROM clinical_note_version n WHERE n.encounter_id = e.id AND n.status = 'SIGNED' ORDER BY n.version DESC LIMIT 1),
                       EXISTS (SELECT 1 FROM prescription p JOIN prescription_version v ON v.prescription_id = p.id WHERE p.encounter_id = e.id AND v.status = 'SIGNED'),
                       (SELECT count(*) FROM lab_order o JOIN lab_order_item i ON i.order_id = o.id WHERE o.encounter_id = e.id)
                  FROM encounter e JOIN facility f ON f.id = e.facility_id JOIN tenant t ON t.id = e.tenant_id WHERE e.id = ?""").param(e)
            .query((rs, n) -> new Visit(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4), rs.getTimestamp(5).toInstant(), rs.getString(6),
                rs.getBoolean(7), rs.getInt(8))).single();
    }

    private Note note(UUID e) {
        return jdbc.sql("""
                SELECT chief_complaint, diagnosis, plan, follow_up, written_at, written_by_name FROM clinical_note_version
                 WHERE encounter_id = ? AND status = 'SIGNED' ORDER BY version DESC LIMIT 1""").param(e)
            .query((rs, n) -> new Note(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getTimestamp(5).toInstant(), rs.getString(6))).optional().orElse(null);
    }

    private Prescription prescription(UUID e) {
        record V(UUID rx, UUID version, int no, Instant at, String by) {}
        var v = jdbc.sql("""
                SELECT p.id, v.id, v.version, v.written_at, v.written_by_name FROM prescription p JOIN prescription_version v ON v.prescription_id = p.id
                 WHERE p.encounter_id = ? AND v.status = 'SIGNED' ORDER BY v.version DESC LIMIT 1""").param(e)
            .query((rs, n) -> new V(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getInt(3), rs.getTimestamp(4).toInstant(), rs.getString(5))).optional();
        if (v.isEmpty()) return null;
        var meds = jdbc.sql("""
                SELECT drug_name, strength, form, dose, dose_unit, frequency, duration_days, timing, instructions FROM prescription_item WHERE version_id = ? ORDER BY line""")
            .param(v.get().version())
            .query((rs, n) -> new Medicine(rs.getString(1), rs.getString(2), rs.getString(3), rs.getBigDecimal(4), rs.getString(5), rs.getString(6),
                (Integer) rs.getObject(7), rs.getString(8), rs.getString(9))).list();
        boolean pdf = jdbc.sql("SELECT count(*) FROM prescription_document WHERE prescription_id = ? AND version = ?").params(v.get().rx(), v.get().no()).query(Long.class).single() > 0;
        return new Prescription(v.get().rx(), v.get().no(), v.get().at(), v.get().by(), meds, pdf);
    }

    private List<LabTest> tests(UUID e) {
        return jdbc.sql("""
                SELECT i.id, i.test_name, i.status, r.id, r.summary, r.abnormal, r.reported_on, rv.reviewed_at, rv.comment
                  FROM lab_order o JOIN lab_order_item i ON i.order_id = o.id
                  LEFT JOIN LATERAL (SELECT * FROM lab_result x WHERE x.order_item_id = i.id ORDER BY x.uploaded_at DESC LIMIT 1) r ON true
                  LEFT JOIN lab_result_review rv ON rv.result_id = r.id
                 WHERE o.encounter_id = ? ORDER BY o.ordered_at, i.test_name""").param(e)
            .query((rs, n) -> {
                boolean cancelled = rs.getString(3).equals("CANCELLED");
                UUID result = rs.getObject(4, UUID.class);
                boolean reviewed = rs.getTimestamp(8) != null;
                LabState st = cancelled ? LabState.CANCELLED : result == null ? LabState.WAITING : reviewed ? LabState.READY : LabState.WITH_DOCTOR;
                return st == LabState.READY
                    ? new LabTest(rs.getObject(1, UUID.class), rs.getString(2), st, result, rs.getString(5), rs.getBoolean(6), rs.getObject(7, LocalDate.class), rs.getString(9))
                    : new LabTest(rs.getObject(1, UUID.class), rs.getString(2), st, null, null, null, null, null);
            }).list();
    }

    private List<Vitals> vitals(UUID e) {
        return jdbc.sql("""
                SELECT v.recorded_at, v.systolic, v.diastolic, v.pulse, v.spo2, v.temperature_c, v.weight_kg, v.glucose_mg_dl FROM vitals v JOIN encounter e ON e.patient_id = v.patient_id
                 WHERE e.id = ? AND v.voided_at IS NULL AND (v.queue_token_id = e.queue_token_id
                       OR (v.facility_id = e.facility_id AND (v.recorded_at AT TIME ZONE 'Asia/Kolkata')::date = (e.care_started_at AT TIME ZONE 'Asia/Kolkata')::date))
                 ORDER BY v.recorded_at""").param(e)
            .query((rs, n) -> new Vitals(rs.getTimestamp(1).toInstant(), (Integer) rs.getObject(2), (Integer) rs.getObject(3), (Integer) rs.getObject(4),
                (Integer) rs.getObject(5), rs.getBigDecimal(6), rs.getBigDecimal(7), (Integer) rs.getObject(8))).list();
    }

    // ---------------------------------------------------------------- DEV-093 who opened the record (EC-09)

    /** The record's access log of the last 12 months, newest first: staff names from the staff list, support as such. */
    public List<Access> accessLog(PatientUser u, UUID patient) {
        return read(u, patient, t -> jdbc.sql("""
                SELECT max(a.occurred_at) AS at, a.actor_id, (array_agg(array_to_string(a.actor_roles, ',') ORDER BY a.occurred_at DESC))[1] AS roles, f.name AS branch, a.resource,
                       count(*) AS times, s.full_name
                  FROM access_log a LEFT JOIN facility f ON f.id = a.facility_id LEFT JOIN staff_member s ON s.user_id = a.actor_id
                 WHERE a.patient_id = ? AND a.occurred_at >= now() - interval '12 months'
                 GROUP BY a.actor_id, s.full_name, f.name, a.resource, date_trunc('hour', a.occurred_at)
                 ORDER BY 1 DESC LIMIT 300""").param(patient)
            .query((rs, n) -> {
                String actor = rs.getString("actor_id"), name = rs.getString("full_name");
                if (name == null) name = actor.startsWith("support:") ? "AmraCare support" : actor.startsWith("system:") ? "AmraCare (automatic)" : "Former staff member";
                return new Access(rs.getTimestamp("at").toInstant(), name, rs.getString("roles") == null || rs.getString("roles").isEmpty() ? List.of() : List.of(rs.getString("roles").split(",")), rs.getString("branch"),
                    rs.getString("resource"), rs.getInt("times"));
            }).list());
    }

    // ---------------------------------------------------------------- files

    public record File(byte[] bytes, String contentType, String name) {}

    /** The PDF of the prescription in force, in the patient's language when one was made in it. */
    public File prescriptionPdf(PatientUser u, UUID patient, UUID rx) {
        return read(u, patient, t -> {
            record D(UUID id, byte[] pdf, int version) {}
            var d = jdbc.sql("""
                    SELECT d.id, d.pdf, d.version FROM prescription_document d JOIN prescription p ON p.id = d.prescription_id JOIN patient pt ON pt.id = p.patient_id
                     WHERE d.prescription_id = ? AND p.patient_id = ?
                       AND d.version = (SELECT max(v.version) FROM prescription_version v WHERE v.prescription_id = p.id AND v.status = 'SIGNED')
                     ORDER BY (d.language = pt.preferred_language) DESC, d.created_at DESC LIMIT 1""").params(rx, patient)
                .query((rs, n) -> new D(rs.getObject(1, UUID.class), rs.getBytes(2), rs.getInt(3))).optional()
                .orElseThrow(() -> new UserError("pdf-not-ready", "The prescription's PDF is not ready yet. Try again in a minute."));
            audit.recordSystem(t, "patient-app", "prescription.opened_in_app", "prescription", rx, Map.of("version", d.version(), "by", u.userId()));
            return new File(d.pdf(), "application/pdf", "prescription.pdf");
        });
    }

    /** A lab report, once a doctor has seen it. */
    public File labReport(PatientUser u, UUID patient, UUID result) {
        return read(u, patient, t -> {
            record R(byte[] file, String type, String name) {}
            var r = jdbc.sql("""
                    SELECT r.file, r.content_type, r.file_name FROM lab_result r JOIN lab_result_review rv ON rv.result_id = r.id
                     WHERE r.id = ? AND r.patient_id = ? AND NOT EXISTS (SELECT 1 FROM lab_result n WHERE n.supersedes = r.id)""").params(result, patient)
                .query((rs, n) -> new R(rs.getBytes(1), rs.getString(2), rs.getString(3))).optional()
                .orElseThrow(() -> new UserError("report-not-ready", "This report is not ready to open yet: the doctor sees it first."));
            audit.recordSystem(t, "patient-app", "lab.report_opened_in_app", "lab_result", result, Map.of("by", u.userId()));
            return new File(r.file(), r.type(), r.name());
        });
    }

    // ---------------------------------------------------------------- bills

    public List<Bill> bills(PatientUser u, UUID patient) {
        return read(u, patient, t -> bills.bills(patient).stream().map(PatientApp::bill).toList());
    }

    public BillDetail bill(PatientUser u, UUID patient, UUID billId) {
        return read(u, patient, t -> bills.bill(patient, billId).map(d -> new BillDetail(bill(d.bill()),
                d.lines().stream().map(l -> new BillLine(l.description(), l.qty(), l.amount())).toList(),
                d.payments().stream().map(p -> new BillPayment(p.number(), p.method(), p.amount(), p.paidAt(), p.status())).toList()))
            .orElseThrow(() -> new UserError("bill-not-found", "That bill is not on this record.")));
    }

    /** UPI for what is due on the bill; the bill shows paid once the gateway confirms (webhook or status check). */
    public UpiPayment payUpi(PatientUser u, UUID patient, UUID billId) {
        UUID tenant = tenantFor(u, patient);
        var p = payments.startUpiFromPatientApp(tenant, patient, billId, "patient:" + u.userId(), u.name() == null ? "Patient app" : u.name() + " (app)");
        return new UpiPayment(p.payment().id(), p.payment().amount(), p.upiLink(), p.qrImage());
    }

    private static Bill bill(PatientAppBills.AppBill b) {
        return new Bill(b.id(), b.number(), b.status(), b.finalisedAt(), b.hospitalBranch(), b.payable(), b.credited(), b.paid(), b.due(), b.upiWaiting());
    }
}
