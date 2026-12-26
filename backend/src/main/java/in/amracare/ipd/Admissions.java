package in.amracare.ipd;

import in.amracare.audit.AuditLog;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.identity.StaffNames;
import in.amracare.ipd.AdmissionDtos.*;
import in.amracare.numbering.NumberSeries;
import in.amracare.shared.Ids;
import in.amracare.shared.IstClock;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * DEV-051 admissions, bed assignments and transfers (handbook 9ak). Reception (PATIENT_REGISTER), nurses and admins
 * (BED_MANAGE) admit a patient to a free bed and move them to another; the old bed goes to cleaning. A bed holds one
 * patient and a patient one bed at a time (EC-32: the bed row is locked, and unique indexes catch any race). A transfer
 * ends one bed assignment and starts the next at the same minute (EC-33). Discharge is DEV-059.
 */
@Service
public class Admissions {
    static final String SERIES = "admission";
    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final NumberSeries numbers;
    private final Clock clock;
    private final IstClock ist;
    private final Beds beds;
    private final BedCharges bedCharges;
    private final RunningBills bills;

    Admissions(JdbcClient jdbc, AuditLog audit, NumberSeries numbers, Clock clock, Beds beds, BedCharges bedCharges, RunningBills bills) {
        this.jdbc = jdbc; this.audit = audit; this.numbers = numbers; this.clock = clock; this.ist = new IstClock(clock); this.beds = beds; this.bedCharges = bedCharges; this.bills = bills;
    }

    @Transactional
    public Admission admit(CurrentUser user, UUID branch, NewAdmission in) {
        requireAdmitter(user, branch);
        TenantScope.apply(jdbc, user.tenantId());
        var p = jdbc.sql("SELECT full_name, merged_into FROM patient WHERE id = ?").param(in.patientId())
            .query((rs, n) -> new String[]{rs.getString(1), rs.getString(2)}).optional()
            .orElseThrow(() -> new UserError("patient-not-found", "That patient was not found."));
        if (p[1] != null) throw new UserError("patient-merged", "This record was merged into another. Admit the patient on the record it was merged into.");
        var open = jdbc.sql("SELECT a.number, b.code FROM admission a JOIN bed_assignment s ON s.admission_id = a.id AND s.ended_at IS NULL JOIN bed b ON b.id = s.bed_id WHERE a.patient_id = ? AND a.status = 'ADMITTED'")
            .param(in.patientId()).query((rs, n) -> rs.getString(1) + " (bed " + rs.getString(2) + ")").optional();
        if (open.isPresent()) throw new UserError("patient-already-admitted", p[0] + " is already admitted, " + open.get() + ". Transfer them to another bed instead.");
        if (jdbc.sql("SELECT deceased_at IS NOT NULL FROM patient WHERE id = ?").param(in.patientId()).query(Boolean.class).single())
            throw new UserError("patient-deceased", p[0] + " is recorded as deceased.");   // DEV-059
        doctor(in.doctorId());
        checkExpected(in.expectedDischargeOn());
        LockedBed bed = lockFreeBed(branch, in.bedId());
        Instant at = minute();
        numbers.ensure(user.tenantId(), branch, SERIES, "IP");
        String number = numbers.next(user.tenantId(), branch, SERIES, ist.today()).toString();
        UUID id = Ids.newId();
        var rule = bedCharges.read(branch);   // DEV-056: the stay is charged by the rule in force now
        try {
            jdbc.sql("INSERT INTO admission (id, tenant_id, facility_id, patient_id, number, doctor_id, reason, admitted_at, admitted_by, expected_discharge_on, bed_day_rule, min_stay_hours) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")
                .params(id, user.tenantId(), branch, in.patientId(), number, in.doctorId(), in.reason().strip(), Timestamp.from(at), user.userId(), in.expectedDischargeOn(),
                    rule.bedDayRule().name(), rule.minStayHours()).update();
        } catch (DuplicateKeyException e) {
            throw new UserError("patient-already-admitted", p[0] + " is already admitted. Transfer them to another bed instead.");
        }
        startStay(user, id, bed, at, null);
        occupy(user, bed, at, in.expectedDischargeOn());
        jdbc.sql("INSERT INTO ipd_tenant (tenant_id) VALUES (?) ON CONFLICT DO NOTHING").param(user.tenantId()).update();
        bedCharges.post(user.tenantId(), id, clock.instant(), user.userId(), StaffNames.of(user));   // day 1 at once
        bills.check(user.tenantId(), id);   // DEV-057: no deposit yet may already be below the level
        audit.record("ipd.admitted", "admission", id, branch, Map.of("number", number, "patient", in.patientId().toString(), "bed", bed.code()));
        return get(user, branch, id);
    }

    @Transactional
    public Admission transfer(CurrentUser user, UUID branch, UUID admissionId, Transfer in) {
        requireAdmitter(user, branch);
        TenantScope.apply(jdbc, user.tenantId());
        Admission a = lockOpen(branch, admissionId, in.version());
        Stay from = a.currentStay();
        if (from.bedId().equals(in.bedId())) throw new UserError("transfer-same-bed", "The patient is already in this bed.");
        // lock both beds in one order, so two transfers the other way round cannot deadlock
        List<UUID> order = new ArrayList<>(List.of(from.bedId(), in.bedId()));
        order.sort(Comparator.naturalOrder());
        LockedBed to = null;
        for (UUID b : order) {
            if (b.equals(in.bedId())) to = lockFreeBed(branch, b);
            else jdbc.sql("SELECT id FROM bed WHERE id = ? FOR UPDATE").param(b).query(UUID.class).single();
        }
        Instant at = minute();
        if (at.isBefore(from.startedAt())) at = from.startedAt();
        endStay(user, from.id(), at, AssignmentEnd.TRANSFER);
        beds.sendToCleaning(user, branch, from.bedId(), BedDtos.HousekeepingReason.TRANSFER);   // DEV-052
        String note = in.note() == null || in.note().isBlank() ? null : in.note().strip();
        startStay(user, admissionId, to, at, note);
        occupy(user, to, at, a.expectedDischargeOn());
        bedCharges.post(user.tenantId(), admissionId, clock.instant(), user.userId(), StaffNames.of(user));   // DEV-056: today at the dearer bed
        bills.check(user.tenantId(), admissionId);
        jdbc.sql("UPDATE admission SET version = version + 1 WHERE id = ?").param(admissionId).update();
        Map<String, Object> d = new LinkedHashMap<>(Map.of("number", a.number(), "from", from.bedCode(), "to", to.code()));
        if (note != null) d.put("note", note);
        audit.record("ipd.transferred", "admission", admissionId, branch, d);
        return get(user, branch, admissionId);
    }

    @Transactional
    public Admission change(CurrentUser user, UUID branch, UUID admissionId, AdmissionChange in) {
        if (!Access.can(user, Permission.BED_MANAGE, branch) && !Access.can(user, Permission.DISCHARGE_SIGN, branch)) requireAdmitter(user, branch);
        TenantScope.apply(jdbc, user.tenantId());
        Admission a = lockOpen(branch, admissionId, in.version());
        doctor(in.doctorId());
        checkExpected(in.expectedDischargeOn());
        if (in.expectedDischargeOn() != null && in.expectedDischargeOn().isBefore(LocalDate.ofInstant(a.admittedAt(), IstClock.IST)))
            throw new UserError("discharge-before-admission", "The expected discharge cannot be before the admission.");
        jdbc.sql("UPDATE admission SET doctor_id = ?, expected_discharge_on = ?, version = version + 1 WHERE id = ?")
            .params(in.doctorId(), in.expectedDischargeOn(), admissionId).update();
        jdbc.sql("UPDATE bed SET expected_discharge_on = ?, version = version + 1 WHERE id = ?").params(in.expectedDischargeOn(), a.currentStay().bedId()).update();
        Map<String, Object> d = new LinkedHashMap<>(Map.of("number", a.number(), "doctor", in.doctorId().toString()));
        d.put("expectedDischargeOn", in.expectedDischargeOn() == null ? "" : in.expectedDischargeOn().toString());
        audit.record("ipd.admission_changed", "admission", admissionId, branch, d);
        return get(user, branch, admissionId);
    }

    /** The patients admitted at the branch now, by ward and bed. */
    @Transactional
    public List<Admission> current(CurrentUser user, UUID branch) {
        readAccess(user, branch);
        List<UUID> ids = jdbc.sql("""
            SELECT a.id FROM admission a JOIN bed_assignment s ON s.admission_id = a.id AND s.ended_at IS NULL
              JOIN bed b ON b.id = s.bed_id JOIN ward w ON w.id = b.ward_id
             WHERE a.facility_id = ? AND a.status = 'ADMITTED' ORDER BY lower(w.name), b.code""").param(branch).query(UUID.class).list();
        List<Admission> out = new ArrayList<>();
        for (UUID id : ids) out.add(load(branch, id));
        return out;
    }

    /** One patient's admissions at the branch, newest first. */
    @Transactional
    public List<Admission> forPatient(CurrentUser user, UUID branch, UUID patientId) {
        readAccess(user, branch);
        return jdbc.sql("SELECT id FROM admission WHERE facility_id = ? AND patient_id = ? ORDER BY admitted_at DESC").params(branch, patientId)
            .query(UUID.class).list().stream().map(id -> load(branch, id)).toList();
    }

    @Transactional
    public Admission get(CurrentUser user, UUID branch, UUID id) {
        readAccess(user, branch);
        return load(branch, id);
    }

    // ---- internals ----

    record LockedBed(UUID id, String code, UUID wardId) {}

    /** Locks the bed and checks it can take a patient now (EC-35: a bed being cleaned cannot). */
    LockedBed lockFreeBed(UUID branch, UUID bedId) {
        var b = jdbc.sql("""
            SELECT b.id, b.code, b.ward_id, b.status, b.active, w.active AS ward_active FROM bed b JOIN ward w ON w.id = b.ward_id
             WHERE b.id = ? AND w.facility_id = ? FOR UPDATE OF b""").params(bedId, branch)
            .query((rs, n) -> new Object[]{new LockedBed(rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, UUID.class)), rs.getString(4), rs.getBoolean(5), rs.getBoolean(6)})
            .optional().orElseThrow(() -> new UserError("bed-not-found", "That bed was not found at this branch."));
        LockedBed bed = (LockedBed) b[0];
        if (!(Boolean) b[2] || !(Boolean) b[3]) throw new UserError("bed-off", "Bed " + bed.code() + " is switched off.");
        switch ((String) b[1]) {
            case "FREE" -> { }
            case "OCCUPIED" -> throw new UserError("bed-taken", "Bed " + bed.code() + " already has a patient. Choose another bed.");
            case "CLEANING" -> throw new UserError("bed-cleaning", "Bed " + bed.code() + " is being cleaned. It can be given once housekeeping marks it ready.");
            default -> throw new UserError("bed-blocked", "Bed " + bed.code() + " is blocked.");
        }
        return bed;
    }

    /**
     * DEV-059: closes the stay at {@code at}: the bed stay ended, the bed sent to cleaning, bed days posted up to then
     * (days after it reversed), the admission discharged with its type. The caller holds the admission's row lock.
     */
    void closeStay(CurrentUser user, UUID branch, UUID admissionId, Instant at, DischargeDtos.Type type) {
        Admission a = load(branch, admissionId);
        if (a.status() != AdmissionStatus.ADMITTED) throw new UserError("admission-closed", "This patient has been discharged.");
        Stay current = a.currentStay();
        if (current != null) {
            if (at.isBefore(current.startedAt())) throw new UserError("discharge-before-stay", "The discharge time is before the patient moved to bed " + current.bedCode() + ".");
            endStay(user, current.id(), at, AssignmentEnd.DISCHARGE);
            beds.sendToCleaning(user, branch, current.bedId(), BedDtos.HousekeepingReason.DISCHARGE);
        }
        jdbc.sql("UPDATE admission SET status = 'DISCHARGED', discharged_at = ?, discharge_type = ?, version = version + 1 WHERE id = ?")
            .params(Timestamp.from(at), type.name(), admissionId).update();
        bedCharges.post(user.tenantId(), admissionId, at, user.userId(), StaffNames.of(user));
    }

    private void startStay(CurrentUser user, UUID admissionId, LockedBed bed, Instant at, String note) {
        try {
            jdbc.sql("INSERT INTO bed_assignment (id, tenant_id, admission_id, bed_id, started_at, started_by, note) VALUES (?, ?, ?, ?, ?, ?, ?)")
                .params(Ids.newId(), user.tenantId(), admissionId, bed.id(), Timestamp.from(at), user.userId(), note).update();
        } catch (DuplicateKeyException e) {   // EC-32: a second save for the same bed
            throw new UserError("bed-taken", "Bed " + bed.code() + " was just given to another patient. Choose another bed.");
        }
    }

    private void endStay(CurrentUser user, UUID stayId, Instant at, AssignmentEnd why) {
        int n = jdbc.sql("UPDATE bed_assignment SET ended_at = ?, ended_by = ?, end_reason = ? WHERE id = ? AND ended_at IS NULL")
            .params(Timestamp.from(at), user.userId(), why.name(), stayId).update();
        if (n == 0) throw new UserError("admission-changed", "Someone else changed this admission. Reload and try again.");
    }

    private void occupy(CurrentUser user, LockedBed bed, Instant at, LocalDate expected) {
        jdbc.sql("UPDATE bed SET status = 'OCCUPIED', occupied_since = ?, expected_discharge_on = ?, blocked_reason = NULL, status_changed_at = ?, status_changed_by = ?, version = version + 1 WHERE id = ?")
            .params(Timestamp.from(at), expected, Timestamp.from(clock.instant()), user.userId(), bed.id()).update();
    }

    private Admission lockOpen(UUID branch, UUID id, Integer version) {
        var found = jdbc.sql("SELECT status, version FROM admission WHERE id = ? AND facility_id = ? FOR UPDATE").params(id, branch)
            .query((rs, n) -> new Object[]{rs.getString(1), rs.getInt(2)}).optional()
            .orElseThrow(() -> new UserError("admission-not-found", "That admission was not found at this branch."));
        if (!"ADMITTED".equals(found[0])) throw new UserError("admission-closed", "This patient has been discharged.");
        if (version == null || !version.equals(found[1])) throw new UserError("admission-changed", "Someone else changed this admission. Reload and try again.");
        return load(branch, id);
    }

    private void doctor(UUID doctorId) {
        boolean active = jdbc.sql("SELECT active FROM doctor WHERE id = ?").param(doctorId).query(Boolean.class).optional()
            .orElseThrow(() -> new UserError("doctor-not-found", "That doctor was not found."));
        if (!active) throw new UserError("doctor-inactive", "This doctor is switched off.");
    }

    private void checkExpected(LocalDate d) {
        if (d != null && d.isBefore(ist.today())) throw new UserError("discharge-in-past", "The expected discharge date cannot be in the past.");
        if (d != null && d.isAfter(ist.today().plusYears(1))) throw new UserError("discharge-too-far", "The expected discharge date is more than a year away.");
    }

    private void requireAdmitter(CurrentUser user, UUID branch) {
        if (!Access.can(user, Permission.BED_MANAGE, branch)) Access.require(user, Permission.PATIENT_REGISTER, branch);
    }

    private void readAccess(CurrentUser user, UUID branch) {
        if (!Access.can(user, Permission.BED_MANAGE, branch) && !Access.can(user, Permission.PATIENT_READ, branch))
            Access.require(user, Permission.SETTINGS_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
    }

    private Instant minute() { return clock.instant().truncatedTo(ChronoUnit.MINUTES); }

    private static final String STAY_SQL = """
        SELECT s.*, b.code, w.name AS ward_name, c.name AS class_name, ci.price_paise FROM bed_assignment s
          JOIN bed b ON b.id = s.bed_id JOIN ward w ON w.id = b.ward_id JOIN bed_class c ON c.id = b.bed_class_id JOIN charge_item ci ON ci.id = c.charge_item_id
         WHERE s.admission_id = ? ORDER BY s.started_at, s.ended_at NULLS LAST""";

    Admission load(UUID branch, UUID id) {
        List<Stay> stays = jdbc.sql(STAY_SQL).param(id).query((rs, n) -> stay(rs)).list();
        LocalDate today = ist.today();
        return jdbc.sql("""
            SELECT a.*, p.full_name, p.mrn, p.sex, p.birth_date, d.full_name AS doctor_name FROM admission a
              JOIN patient p ON p.id = a.patient_id JOIN doctor d ON d.id = a.doctor_id WHERE a.id = ? AND a.facility_id = ?""").params(id, branch)
            .query((rs, n) -> {
                LocalDate born = rs.getObject("birth_date", LocalDate.class);
                Timestamp dis = rs.getTimestamp("discharged_at");
                Stay current = stays.stream().filter(s -> s.endedAt() == null).findFirst().orElse(null);
                return new Admission(id, rs.getString("number"), rs.getObject("patient_id", UUID.class), rs.getString("full_name"), rs.getString("mrn"),
                    rs.getString("sex"), born == null ? null : Period.between(born, today).getYears(), rs.getObject("doctor_id", UUID.class),
                    rs.getString("doctor_name"), rs.getString("reason"), rs.getTimestamp("admitted_at").toInstant(), rs.getObject("expected_discharge_on", LocalDate.class),
                    AdmissionStatus.valueOf(rs.getString("status")), dis == null ? null : dis.toInstant(), current, stays, rs.getInt("version"));
            }).optional().orElseThrow(() -> new UserError("admission-not-found", "That admission was not found at this branch."));
    }

    private static Stay stay(ResultSet rs) throws SQLException {
        Timestamp end = rs.getTimestamp("ended_at");
        String why = rs.getString("end_reason");
        return new Stay(rs.getObject("id", UUID.class), rs.getObject("bed_id", UUID.class), rs.getString("code"), rs.getString("ward_name"), rs.getString("class_name"),
            Beds.rupees(rs.getLong("price_paise")), rs.getTimestamp("started_at").toInstant(), end == null ? null : end.toInstant(),
            why == null ? null : AssignmentEnd.valueOf(why), rs.getString("note"));
    }
}
