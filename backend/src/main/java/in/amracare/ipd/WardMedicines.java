package in.amracare.ipd;

import in.amracare.audit.AuditLog;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.ipd.AdmissionDtos.Admission;
import in.amracare.ipd.WardMedicineDtos.*;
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
 * DEV-053 ward medicine orders and the medicine round (handbook 9am). Doctors (PRESCRIPTION_WRITE) order and stop.
 * Nurses (BED_MANAGE and PATIENT_READ_CLINICAL together) record doses; a GIVEN dose needs the patient's wristband
 * scanned, and a scan of anyone else's wristband is always refused (EC-22). Clinical readers see the round.
 */
@Service
public class WardMedicines {
    static final String WRISTBAND_PREFIX = "AMRW1:";
    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final Admissions admissions;
    private final Clock clock;

    WardMedicines(JdbcClient jdbc, AuditLog audit, Admissions admissions, Clock clock) { this.jdbc = jdbc; this.audit = audit; this.admissions = admissions; this.clock = clock; }

    /** What the wristband QR holds: the IP number, which names one admission in the hospital. */
    static String wristbandCode(String admissionNumber) { return WRISTBAND_PREFIX + admissionNumber; }

    @Transactional
    public MedicineRound order(CurrentUser user, UUID branch, UUID admissionId, NewOrder in) {
        Access.require(user, Permission.PRESCRIPTION_WRITE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        Admission a = open(branch, admissionId);
        Instant now = clock.instant().truncatedTo(ChronoUnit.MINUTES);
        Instant starts = in.startsAt() == null ? now : in.startsAt().truncatedTo(ChronoUnit.MINUTES);
        if (starts.isBefore(now.minus(Duration.ofHours(1)))) throw new UserError("order-start-past", "An order cannot start more than an hour ago.");
        if (starts.isAfter(now.plus(Duration.ofDays(7)))) throw new UserError("order-start-far", "An order can start at most a week ahead.");
        UUID id = Ids.newId();
        jdbc.sql("INSERT INTO ward_medication_order (id, tenant_id, facility_id, admission_id, drug, dose, route, frequency, instructions, starts_at, ordered_at, ordered_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")
            .params(id, user.tenantId(), branch, admissionId, in.drug().strip(), in.dose().strip(), in.route().name(), in.frequency().name(),
                blank(in.instructions()), Timestamp.from(starts), Timestamp.from(clock.instant()), user.userId()).update();
        audit.record("ipd.med_ordered", "admission", admissionId, branch, Map.of("order", id.toString(), "drug", in.drug().strip(), "dose", in.dose().strip(),
            "route", in.route().name(), "frequency", in.frequency().name()));
        return round(a, LocalDate.ofInstant(starts, IstClock.IST));
    }

    @Transactional
    public MedicineRound stop(CurrentUser user, UUID branch, UUID admissionId, UUID orderId, StopOrder in) {
        Access.require(user, Permission.PRESCRIPTION_WRITE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        Admission a = open(branch, admissionId);
        int n = jdbc.sql("UPDATE ward_medication_order SET stopped_at = ?, stopped_by = ?, stop_reason = ? WHERE id = ? AND admission_id = ? AND stopped_at IS NULL")
            .params(Timestamp.from(clock.instant()), user.userId(), in.reason().strip(), orderId, admissionId).update();
        if (n == 0) throw new UserError("order-not-active", "That medicine order was not found or is already stopped.");
        audit.record("ipd.med_stopped", "admission", admissionId, branch, Map.of("order", orderId.toString(), "reason", in.reason().strip()));
        return round(a, new IstClock(clock).today());
    }

    @Transactional
    public MedicineRound recordDose(CurrentUser user, UUID branch, UUID admissionId, UUID orderId, NewDose in) {
        Access.require(user, Permission.BED_MANAGE, branch);
        Access.require(user, Permission.PATIENT_READ_CLINICAL, branch);
        TenantScope.apply(jdbc, user.tenantId());
        Admission a = open(branch, admissionId);
        var o = jdbc.sql("SELECT frequency, starts_at, stopped_at, drug FROM ward_medication_order WHERE id = ? AND admission_id = ?").params(orderId, admissionId)
            .query((rs, n) -> new Object[]{Frequency.valueOf(rs.getString(1)), rs.getTimestamp(2).toInstant(), rs.getTimestamp(3), rs.getString(4)}).optional()
            .orElseThrow(() -> new UserError("order-not-found", "That medicine order was not found for this patient."));
        Frequency f = (Frequency) o[0];
        Instant starts = (Instant) o[1];
        Instant stopped = o[2] == null ? null : ((Timestamp) o[2]).toInstant();
        Instant now = clock.instant();

        // EC-22: the wristband says who the patient is; another patient's band is never accepted
        String scanned = in.wristbandCode() == null ? null : in.wristbandCode().strip();
        boolean scannedOk = false;
        if (scanned != null && !scanned.isEmpty()) {
            if (!scanned.equals(wristbandCode(a.number()))) {
                String other = scanned.startsWith(WRISTBAND_PREFIX) ? patientOnBand(scanned.substring(WRISTBAND_PREFIX.length())) : null;
                audit.recordRefused("ipd.wristband_mismatch", "admission", admissionId, branch, Map.of("order", orderId.toString(), "scanned", scanned));
                throw new UserError("wristband-mismatch", other == null
                    ? "This wristband is not " + a.patientName() + "'s. Do not give the medicine; check the patient."
                    : "This wristband is " + other + "'s, not " + a.patientName() + "'s. Do not give the medicine; check the patient.");
            }
            scannedOk = true;
        }
        String override = blank(in.overrideReason());
        if (in.status() == DoseStatus.GIVEN && !scannedOk && override == null)
            throw new UserError("wristband-needed", "Scan the patient's wristband before giving the medicine, or say why it cannot be scanned.");
        String note = blank(in.note());
        if (in.status() != DoseStatus.GIVEN && note == null) throw new UserError("dose-note-needed", "Say why the dose was not given.");

        Instant slot = in.slotAt();
        if (f == Frequency.SOS) {
            if (slot != null) throw new UserError("dose-not-scheduled", "An as-needed medicine has no dose times; record it without one.");
            if (stopped != null || now.isBefore(starts)) throw new UserError("order-not-active", "This medicine order is not running now.");
        } else {
            if (slot == null) throw new UserError("dose-slot-needed", "Choose which dose time this is.");
            if (!WardSchedule.isSlot(f, starts, stopped, slot)) throw new UserError("dose-not-scheduled", "That is not a dose time of this order.");
            if (slot.isAfter(now.plus(Duration.ofHours(1)))) throw new UserError("dose-too-early", "This dose is not due yet: it can be recorded from an hour before its time.");
        }
        UUID id = Ids.newId();
        try {
            jdbc.sql("INSERT INTO medication_administration (id, tenant_id, order_id, admission_id, slot_at, status, recorded_at, recorded_by, wristband_scanned, override_reason, note) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")
                .params(id, user.tenantId(), orderId, admissionId, slot == null ? null : Timestamp.from(slot), in.status().name(), Timestamp.from(now), user.userId(),
                    scannedOk, scannedOk ? null : override, note).update();
        } catch (DuplicateKeyException e) {
            throw new UserError("dose-recorded", "This dose has already been recorded.");
        }
        Map<String, Object> d = new LinkedHashMap<>(Map.of("order", orderId.toString(), "drug", o[3], "status", in.status().name(), "scanned", scannedOk));
        if (slot != null) d.put("slot", slot.toString());
        if (!scannedOk && override != null) d.put("override", override);
        audit.record("ipd.dose_recorded", "admission", admissionId, branch, d);
        return round(a, slot == null ? new IstClock(clock).today() : LocalDate.ofInstant(slot, IstClock.IST));
    }

    @Transactional
    public MedicineRound round(CurrentUser user, UUID branch, UUID admissionId, LocalDate day) {
        Access.require(user, Permission.PATIENT_READ_CLINICAL, branch);
        TenantScope.apply(jdbc, user.tenantId());
        Admission a = admissions.load(branch, admissionId);
        return round(a, day == null ? new IstClock(clock).today() : day);
    }

    // ---- internals ----

    private Admission open(UUID branch, UUID admissionId) {
        Admission a = admissions.load(branch, admissionId);
        if (a.status() != AdmissionDtos.AdmissionStatus.ADMITTED) throw new UserError("admission-closed", "This patient has been discharged.");
        return a;
    }

    private String patientOnBand(String number) {
        return jdbc.sql("SELECT p.full_name || ' (' || a.number || ')' FROM admission a JOIN patient p ON p.id = a.patient_id WHERE a.number = ? LIMIT 1")
            .param(number).query(String.class).optional().orElse(null);
    }

    MedicineRound round(Admission a, LocalDate day) {
        Instant now = clock.instant();
        Instant dayStart = day.atStartOfDay(IstClock.IST).toInstant(), dayEnd = day.plusDays(1).atStartOfDay(IstClock.IST).toInstant();
        List<Dose> doses = new ArrayList<>();
        Map<UUID, List<Dose>> byOrder = new HashMap<>();
        jdbc.sql("SELECT * FROM medication_administration WHERE admission_id = ? AND ((slot_at >= ? AND slot_at < ?) OR (slot_at IS NULL AND recorded_at >= ? AND recorded_at < ?)) ORDER BY recorded_at")
            .params(a.id(), Timestamp.from(dayStart), Timestamp.from(dayEnd), Timestamp.from(dayStart), Timestamp.from(dayEnd))
            .query((rs, n) -> { byOrder.computeIfAbsent(rs.getObject("order_id", UUID.class), k -> new ArrayList<>()).add(dose(rs)); return null; }).list();
        List<Order> orders = jdbc.sql("SELECT * FROM ward_medication_order WHERE admission_id = ? AND starts_at < ? AND (stopped_at IS NULL OR stopped_at >= ?) ORDER BY ordered_at")
            .params(a.id(), Timestamp.from(dayEnd), Timestamp.from(dayStart)).query((rs, n) -> {
                UUID id = rs.getObject("id", UUID.class);
                Frequency f = Frequency.valueOf(rs.getString("frequency"));
                Instant starts = rs.getTimestamp("starts_at").toInstant();
                Timestamp st = rs.getTimestamp("stopped_at");
                Instant stopped = st == null ? null : st.toInstant();
                List<Dose> mine = byOrder.getOrDefault(id, List.of());
                List<Slot> slots = new ArrayList<>();
                for (Instant at : WardSchedule.slots(f, starts, stopped, day)) {
                    Dose d = mine.stream().filter(x -> at.equals(x.slotAt())).findFirst().orElse(null);
                    slots.add(new Slot(at, d != null ? SlotState.RECORDED : state(at, now), d));
                }
                return new Order(id, rs.getString("drug"), rs.getString("dose"), Route.valueOf(rs.getString("route")), f, rs.getString("instructions"),
                    starts, rs.getTimestamp("ordered_at").toInstant(), rs.getString("ordered_by"), stopped, rs.getString("stop_reason"),
                    slots, mine.stream().filter(x -> x.slotAt() == null).toList());
            }).list();
        var s = a.currentStay();
        return new MedicineRound(a.id(), a.number(), a.patientName(), a.patientMrn(), a.patientSex(), a.patientAge(), s == null ? null : s.bedCode(),
            s == null ? null : s.wardName(), wristbandCode(a.number()), day, orders);
    }

    static SlotState state(Instant slot, Instant now) {
        if (now.isAfter(slot.plus(Duration.ofHours(1)))) return SlotState.OVERDUE;
        if (!now.isBefore(slot.minus(Duration.ofHours(1)))) return SlotState.DUE;
        return SlotState.UPCOMING;
    }

    private static Dose dose(ResultSet rs) throws SQLException {
        Timestamp slot = rs.getTimestamp("slot_at");
        return new Dose(rs.getObject("id", UUID.class), slot == null ? null : slot.toInstant(), DoseStatus.valueOf(rs.getString("status")),
            rs.getTimestamp("recorded_at").toInstant(), rs.getString("recorded_by"), rs.getBoolean("wristband_scanned"), rs.getString("override_reason"), rs.getString("note"));
    }

    private static String blank(String s) { return s == null || s.isBlank() ? null : s.strip(); }
}
