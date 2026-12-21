package in.amracare.opd;

import in.amracare.audit.AuditLog;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.notification.NotificationRequest;
import in.amracare.notification.Notifications;
import in.amracare.opd.AppointmentDtos.*;
import in.amracare.patient.PatientRegistry;
import in.amracare.shared.Ids;
import in.amracare.shared.IstClock;
import in.amracare.shared.Lang;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * DEV-026 appointments and the waitlist (handbook 9i).
 * <ul>
 *   <li>Booking: an open session's slot, not past, not taken, not held by an offer, within the session's cap; one
 *       appointment per patient per session. Two desks booking one slot at once: the database lets one win.</li>
 *   <li>"Delete" = cancel with a reason: hidden from lists, kept as history, the patient told (unless unticked), and
 *       the freed slot offered to the waitlist.</li>
 *   <li>EC-14 check-in: within {@code grace-minutes} of the slot the patient keeps the slot's place; later they join
 *       the walk-ins.</li>
 *   <li>EC-15 waitlist: a freed future slot is offered to the first waiting patient for {@code offer-minutes}, then
 *       the next; one offer per slot at a time; the slot is held while offered.</li>
 * </ul>
 * Every public method checks permissions itself (APPOINTMENT_MANAGE to change, SCHEDULE_READ and PATIENT_READ to
 * read) at the session's branch, works inside the hospital's scope, first ends offers that ran out, and audits changes.
 */
@Service
public class Appointments {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");

    private final JdbcClient jdbc;
    private final Schedules schedules;
    private final PatientRegistry patients;
    private final Notifications notifications;
    private final AuditLog audit;
    private final OpdProperties props;
    private final Clock clock;
    private final ObjectProvider<TokenQueue> queue;            // DEV-027: check-in issues a token (TokenQueue also uses Appointments)

    Appointments(JdbcClient jdbc, Schedules schedules, PatientRegistry patients, Notifications notifications, AuditLog audit,
                 OpdProperties props, Clock clock, ObjectProvider<TokenQueue> queue) {
        this.jdbc = jdbc; this.schedules = schedules; this.patients = patients; this.notifications = notifications;
        this.audit = audit; this.props = props; this.clock = clock; this.queue = queue;
    }

    private LocalDateTime now() { return new IstClock(clock).now(); }
    private LocalDate today() { return new IstClock(clock).today(); }

    // ================================================================ reading

    @Transactional
    public SessionBook sessionBook(CurrentUser user, String key, boolean includeCancelled) {
        TenantScope.apply(jdbc, user.tenantId());
        var s = session(user, key);
        Access.require(user, Permission.SCHEDULE_READ, s.facilityId());
        Access.require(user, Permission.PATIENT_READ, s.facilityId());
        sweepInScope(user.tenantId());
        List<Appointment> appts = jdbc.sql(SELECT + " WHERE a.session_key = ? AND (? OR a.status <> 'CANCELLED') ORDER BY a.slot_start, a.booked_at")
            .params(key, includeCancelled).query((rs, n) -> appointment(rs, s.doctorName())).list();
        List<WaitlistEntry> waitlist = waitlist(key);
        LocalDateTime now = now();
        Map<LocalDateTime, Appointment> bySlot = new HashMap<>();
        for (var a : appts) if (a.status() != Status.CANCELLED) bySlot.put(a.slotStart(), a);
        Map<LocalDateTime, UUID> held = new HashMap<>();
        for (var w : waitlist) if (w.status() == WaitStatus.OFFERED) held.put(w.offerSlotStart(), w.id());
        List<Slot> slots = new ArrayList<>();
        int free = 0;
        for (LocalDateTime t : s.slots()) {
            var a = bySlot.get(t);
            SlotState state = a != null ? SlotState.BOOKED : held.containsKey(t) ? SlotState.HELD : t.isBefore(now) ? SlotState.PAST : SlotState.FREE;
            if (state == SlotState.FREE) free++;
            slots.add(new Slot(t, state, a == null ? null : a.id(), held.get(t)));
        }
        int booked = (int) appts.stream().filter(a -> a.status() != Status.CANCELLED).count();
        boolean capped = s.maxPatients() != null && booked >= s.maxPatients();
        if (capped) free = 0;
        return new SessionBook(s, slots, appts, waitlist, booked, free, free == 0, props.graceMinutes(), props.offerMinutes());
    }

    /** A patient's appointments from {@code daysBack} days ago on, newest session last. */
    @Transactional(readOnly = true)
    public List<Appointment> forPatient(CurrentUser user, UUID branch, UUID patientId, int daysBack) {
        Access.require(user, Permission.PATIENT_READ, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return jdbc.sql(SELECT + " WHERE a.patient_id = ? AND a.session_date >= ? ORDER BY a.slot_start")
            .params(patientId, today().minusDays(Math.max(0, Math.min(daysBack, 366))))
            .query((rs, n) -> appointment(rs, rs.getString("doctor_name"))).list().stream()
            .filter(a -> user.facilityIds().contains(a.facilityId())).toList();
    }

    // ================================================================ booking, check-in, cancel

    @Transactional
    public Appointment book(CurrentUser user, NewAppointment in) {
        TenantScope.apply(jdbc, user.tenantId());
        var s = session(user, in.sessionKey());
        Access.require(user, Permission.APPOINTMENT_MANAGE, s.facilityId());
        sweepInScope(user.tenantId());
        Source source = in.source() == null ? Source.DESK : in.source();
        if (source == Source.WAITLIST) throw new UserError("bad-source", "A waitlist booking is made by accepting the offer.");
        // DEV-026A: a desk booking tells nobody unless asked (the patient is standing there); phone and doctor bookings do
        boolean tell = in.tellPatient() != null ? in.tellPatient() : source != Source.DESK;
        UUID id = bookInScope(user, s, in.slotStart(), in.patientId(), source, in.note(), null, tell);
        return appointment(id);
    }

    private UUID bookInScope(CurrentUser user, ScheduleDtos.Session s, LocalDateTime slot, UUID patientId, Source source,
                             String note, UUID offerEntry, boolean notify) {
        if (s.status() != SessionCalendar.Status.OPEN)
            throw new UserError("session-closed", "This session is not open" + (s.reason() == null ? "." : ": " + s.reason()));
        if (!s.slots().contains(slot)) throw new UserError("not-a-slot", "That time is not one of this session's slots.");
        if (slot.isBefore(now())) throw new UserError("slot-in-past", "That slot has already passed.");
        var p = patients.contact(user.tenantId(), patientId).orElseThrow(() -> new UserError("patient-not-found", "That patient record was not found."));
        if (p.mergedInto() != null) throw new UserError("patient-merged", "This record was merged into another; book on that one.");
        TenantScope.apply(jdbc, user.tenantId());
        UUID holder = jdbc.sql("SELECT id FROM waitlist_entry WHERE session_key = ? AND offer_slot_start = ? AND status = 'OFFERED'")
            .params(s.key(), slot).query(UUID.class).optional().orElse(null);
        if (holder != null && !holder.equals(offerEntry))
            throw new UserError("slot-held", "This slot is being offered to a patient on the waitlist for a few minutes.");
        if (jdbc.sql("SELECT count(*) FROM appointment WHERE patient_id = ? AND session_key = ? AND status <> 'CANCELLED'")
                .params(patientId, s.key()).query(Integer.class).single() > 0)
            throw new UserError("already-booked", "This patient already has an appointment in this session.");
        if (s.maxPatients() != null && jdbc.sql("SELECT count(*) FROM appointment WHERE session_key = ? AND status <> 'CANCELLED'")
                .param(s.key()).query(Integer.class).single() >= s.maxPatients())
            throw new UserError("session-full", "This session has reached the doctor's limit of patients.");
        UUID id = Ids.newId();
        try {
            jdbc.sql("""
                INSERT INTO appointment (id, tenant_id, facility_id, doctor_id, patient_id, session_key, session_date, slot_start,
                                         slot_minutes, source, note, booked_at, booked_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(id, user.tenantId(), s.facilityId(), s.doctorId(), patientId, s.key(), s.date(), slot, s.slotMinutes(),
                    source.name(), blankToNull(note), Timestamp.from(clock.instant()), user.userId())
                .update();
        } catch (DuplicateKeyException e) {
            String m = String.valueOf(e.getMessage());
            if (m.contains("appointment_one_per_session"))
                throw new UserError("already-booked", "This patient already has an appointment in this session.");
            throw new UserError("slot-taken", "Someone booked this slot just now. Choose another.");
        }
        audit.record("appointment.booked", "appointment", id, s.facilityId(),
            Map.of("patient", patientId.toString(), "session", s.key(), "slot", slot.toString(), "source", source.name()));
        if (notify && p.phone() != null)
            message(user.tenantId(), p, "opd.appointment_booked", s.doctorName(), slot, Map.of(), "appt-booked:" + id);
        return id;
    }

    /**
     * DEV-047: the free slots of a session for the public booking page (times only, nobody's details). Same rules as
     * the desk's book: not past, not booked, not held by a waitlist offer, none once the doctor's limit is reached.
     */
    List<LocalDateTime> freeSlots(UUID tenantId, ScheduleDtos.Session s) {
        if (s.status() != SessionCalendar.Status.OPEN) return List.of();
        TenantScope.apply(jdbc, tenantId);
        sweepInScope(tenantId);
        var taken = new HashSet<>(jdbc.sql("SELECT slot_start FROM appointment WHERE session_key = ? AND status <> 'CANCELLED'")
            .param(s.key()).query(LocalDateTime.class).list());
        if (s.maxPatients() != null && taken.size() >= s.maxPatients()) return List.of();
        taken.addAll(jdbc.sql("SELECT offer_slot_start FROM waitlist_entry WHERE session_key = ? AND status = 'OFFERED'")
            .param(s.key()).query(LocalDateTime.class).list());
        LocalDateTime now = now();
        return s.slots().stream().filter(t -> !t.isBefore(now) && !taken.contains(t)).toList();
    }

    /**
     * DEV-047: a booking from the public page, after the patient confirmed the code sent to their mobile. Nobody is
     * signed in: run inside AuditLog.asSystem; booked_by is "system:web-booking". The patient is told (opd.appointment_booked).
     */
    UUID bookFromWeb(UUID tenantId, ScheduleDtos.Session s, LocalDateTime slot, UUID patientId) {
        TenantScope.apply(jdbc, tenantId);
        sweepInScope(tenantId);
        var system = new CurrentUser("system:web-booking", tenantId, java.util.Set.of(s.facilityId()), java.util.Set.of());
        return bookInScope(system, s, slot, patientId, Source.WEB, "Booked on the web page", null, true);
    }

    /** EC-14: the patient is here. On time (up to the grace minutes after the slot) keeps the slot's place. */
    @Transactional
    public Appointment checkIn(CurrentUser user, UUID id) {
        TenantScope.apply(jdbc, user.tenantId());
        var a = appointment(id);
        Access.require(user, Permission.APPOINTMENT_MANAGE, a.facilityId());
        if (a.status() != Status.BOOKED)
            throw new UserError(a.status() == Status.ARRIVED ? "already-arrived" : "appointment-cancelled",
                a.status() == Status.ARRIVED ? "The patient is already checked in." : "This appointment was cancelled.");
        if (!a.sessionDate().equals(today())) throw new UserError("not-today", "Patients can be checked in only on the day of the appointment.");
        boolean onTime = !now().isAfter(a.slotStart().plusMinutes(props.graceMinutes()));
        jdbc.sql("UPDATE appointment SET status = 'ARRIVED', arrived_at = ?, arrived_on_time = ?, version = version + 1 WHERE id = ?")
            .params(Timestamp.from(clock.instant()), onTime, id).update();
        audit.record("appointment.arrived", "appointment", id, a.facilityId(), Map.of("onTime", onTime));
        queue.getObject().issueForArrival(user, id, a.sessionKey(), a.patientId(), a.slotStart(), onTime);   // DEV-027
        TenantScope.apply(jdbc, user.tenantId());
        return appointment(id);
    }

    /** "Delete": cancelled with a reason, kept as history, the patient told, the slot offered to the waitlist. */
    @Transactional
    public Appointment cancel(CurrentUser user, UUID id, CancelAppointment in) {
        TenantScope.apply(jdbc, user.tenantId());
        var a = appointment(id);
        Access.require(user, Permission.APPOINTMENT_MANAGE, a.facilityId());
        if (a.status() == Status.CANCELLED) throw new UserError("already-cancelled", "This appointment is already cancelled.");
        sweepInScope(user.tenantId());
        jdbc.sql("""
            UPDATE appointment SET status = 'CANCELLED', cancelled_at = ?, cancelled_by = ?, cancel_reason = ?, version = version + 1
             WHERE id = ?""")
            .params(Timestamp.from(clock.instant()), user.userId(), clean(in.reason()), id).update();
        audit.record("appointment.cancelled", "appointment", id, a.facilityId(),
            Map.of("patient", a.patientId().toString(), "slot", a.slotStart().toString(), "reason", clean(in.reason())));
        if (!Boolean.FALSE.equals(in.tellPatient()) && a.status() == Status.BOOKED)
            patients.contact(user.tenantId(), a.patientId()).filter(p -> p.phone() != null).ifPresent(p ->
                message(user.tenantId(), p, "opd.appointment_cancelled", a.doctorName(), a.slotStart(), Map.of(), "appt-cancelled:" + id));
        TenantScope.apply(jdbc, user.tenantId());
        offerNext(user.tenantId(), a.sessionKey(), a.slotStart(), "system:" + user.userId());
        return appointment(id);
    }

    // ================================================================ waitlist (EC-15)

    @Transactional
    public WaitlistEntry join(CurrentUser user, NewWaitlistEntry in) {
        TenantScope.apply(jdbc, user.tenantId());
        var s = session(user, in.sessionKey());
        Access.require(user, Permission.APPOINTMENT_MANAGE, s.facilityId());
        sweepInScope(user.tenantId());
        if (s.status() != SessionCalendar.Status.OPEN) throw new UserError("session-closed", "This session is not open.");
        if (!s.end().isAfter(now())) throw new UserError("session-over", "This session is already over.");
        var book = sessionBook(user, s.key(), false);
        if (!book.full()) throw new UserError("slot-available", "There is a free slot in this session; book it instead.");
        var p = patients.contact(user.tenantId(), in.patientId()).orElseThrow(() -> new UserError("patient-not-found", "That patient record was not found."));
        if (p.mergedInto() != null) throw new UserError("patient-merged", "This record was merged into another; use that one.");
        TenantScope.apply(jdbc, user.tenantId());
        if (book.appointments().stream().anyMatch(a -> a.patientId().equals(in.patientId())))
            throw new UserError("already-booked", "This patient already has an appointment in this session.");
        UUID id = Ids.newId();
        try {
            jdbc.sql("""
                INSERT INTO waitlist_entry (id, tenant_id, facility_id, doctor_id, patient_id, session_key, session_date, note,
                                            created_at, created_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(id, user.tenantId(), s.facilityId(), s.doctorId(), in.patientId(), s.key(), s.date(), blankToNull(in.note()),
                    Timestamp.from(clock.instant()), user.userId())
                .update();
        } catch (DuplicateKeyException e) {
            throw new UserError("already-waiting", "This patient is already on the waitlist for this session.");
        }
        audit.record("waitlist.joined", "appointment", id, s.facilityId(), Map.of("patient", in.patientId().toString(), "session", s.key()));
        return entry(id);
    }

    /** The patient takes the offered slot (they replied or called): booked from the waitlist. */
    @Transactional
    public WaitlistEntry accept(CurrentUser user, UUID entryId) {
        TenantScope.apply(jdbc, user.tenantId());
        var e = entry(entryId);
        var s = session(user, e.sessionKey());
        Access.require(user, Permission.APPOINTMENT_MANAGE, s.facilityId());
        sweepInScope(user.tenantId());
        e = entry(entryId);
        if (e.status() == WaitStatus.EXPIRED) throw new UserError("offer-expired", "The offer ran out and has passed to the next patient.");
        if (e.status() != WaitStatus.OFFERED) throw new UserError("no-offer", "This patient has no open offer.");
        UUID appt = bookInScope(user, s, e.offerSlotStart(), e.patientId(), Source.WAITLIST, e.note(), e.id(), true);
        resolve(e.id(), "BOOKED", user.userId(), null, appt);
        audit.record("waitlist.accepted", "appointment", appt, s.facilityId(), Map.of("entry", e.id().toString()));
        return entry(entryId);
    }

    @Transactional
    public WaitlistEntry decline(CurrentUser user, UUID entryId) {
        TenantScope.apply(jdbc, user.tenantId());
        var e = entry(entryId);
        var s = session(user, e.sessionKey());
        Access.require(user, Permission.APPOINTMENT_MANAGE, s.facilityId());
        sweepInScope(user.tenantId());
        e = entry(entryId);
        if (e.status() != WaitStatus.OFFERED) throw new UserError("no-offer", "This patient has no open offer.");
        resolve(e.id(), "DECLINED", user.userId(), "declined the offer", null);
        audit.record("waitlist.declined", "appointment", e.id(), s.facilityId(), Map.of("slot", e.offerSlotStart().toString()));
        offerNext(user.tenantId(), e.sessionKey(), e.offerSlotStart(), "system:" + user.userId());
        return entry(entryId);
    }

    @Transactional
    public WaitlistEntry remove(CurrentUser user, UUID entryId, RemoveWaitlistEntry in) {
        TenantScope.apply(jdbc, user.tenantId());
        var e = entry(entryId);
        var s = session(user, e.sessionKey());
        Access.require(user, Permission.APPOINTMENT_MANAGE, s.facilityId());
        if (e.status() != WaitStatus.WAITING && e.status() != WaitStatus.OFFERED)
            throw new UserError("not-waiting", "This patient is no longer waiting.");
        resolve(e.id(), "REMOVED", user.userId(), clean(in.reason()), null);
        audit.record("waitlist.removed", "appointment", e.id(), s.facilityId(), Map.of("reason", clean(in.reason())));
        if (e.status() == WaitStatus.OFFERED) offerNext(user.tenantId(), e.sessionKey(), e.offerSlotStart(), "system:" + user.userId());
        return entry(entryId);
    }

    /**
     * Ends the hospital's offers that ran out and offers each slot to the next patient. Called at the start of every
     * appointment operation and by OfferTimer every few seconds; runs inside the caller's transaction and scope.
     */
    void sweepInScope(UUID tenantId) {
        Instant now = clock.instant();
        for (int guard = 0; guard < 100; guard++) {
            var due = jdbc.sql("""
                SELECT id, session_key, offer_slot_start FROM waitlist_entry
                 WHERE status = 'OFFERED' AND offer_expires_at <= ? ORDER BY offer_expires_at LIMIT 1 FOR UPDATE SKIP LOCKED""")
                .param(Timestamp.from(now))
                .query((rs, n) -> new Object[] {rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, LocalDateTime.class)})
                .optional();
            if (due.isEmpty()) return;
            UUID id = (UUID) due.get()[0];
            resolve(id, "EXPIRED", "system", "no answer in time", null);
            audit.recordSystem(tenantId, "waitlist-offers", "waitlist.expired", "appointment", id, Map.of("slot", due.get()[2].toString()));
            offerNext(tenantId, (String) due.get()[1], (LocalDateTime) due.get()[2], "system");
        }
    }

    /** Offer a freed slot to the first patient still waiting, if the slot is in the future and free. */
    private void offerNext(UUID tenantId, String key, LocalDateTime slot, String by) {
        if (!slot.isAfter(now())) return;
        var s = schedules.sessionByKey(tenantId, key);
        TenantScope.apply(jdbc, tenantId);
        if (s.isEmpty() || s.get().status() != SessionCalendar.Status.OPEN || !s.get().slots().contains(slot)) return;
        boolean taken = jdbc.sql("SELECT count(*) FROM appointment WHERE session_key = ? AND slot_start = ? AND status <> 'CANCELLED'")
            .params(key, slot).query(Integer.class).single() > 0
            || jdbc.sql("SELECT count(*) FROM waitlist_entry WHERE session_key = ? AND offer_slot_start = ? AND status = 'OFFERED'")
            .params(key, slot).query(Integer.class).single() > 0;
        if (taken) return;
        var next = jdbc.sql("""
            SELECT id, patient_id FROM waitlist_entry WHERE session_key = ? AND status = 'WAITING'
             ORDER BY created_at, id LIMIT 1 FOR UPDATE SKIP LOCKED""")
            .param(key).query((rs, n) -> new UUID[] {rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)}).optional();
        if (next.isEmpty()) return;
        UUID id = next.get()[0];
        Instant expires = clock.instant().plus(Duration.ofMinutes(props.offerMinutes()));
        jdbc.sql("""
            UPDATE waitlist_entry SET status = 'OFFERED', offer_slot_start = ?, offered_at = ?, offer_expires_at = ?, version = version + 1
             WHERE id = ?""")
            .params(slot, Timestamp.from(clock.instant()), Timestamp.from(expires), id).update();
        jdbc.sql("""
            INSERT INTO waitlist_offer_timer (entry_id, tenant_id, expires_at) VALUES (?, ?, ?)
            ON CONFLICT (entry_id) DO UPDATE SET expires_at = EXCLUDED.expires_at, done = false""")
            .params(id, tenantId, Timestamp.from(expires)).update();
        audit.recordSystem(tenantId, "waitlist-offers", "waitlist.offered", "appointment", id,
            Map.of("slot", slot.toString(), "expires", expires.toString(), "after", by));
        patients.contact(tenantId, next.get()[1]).filter(p -> p.phone() != null).ifPresent(p ->
            message(tenantId, p, "opd.slot_offered", s.get().doctorName(), slot,
                Map.of("minutes", String.valueOf(props.offerMinutes())), "slot-offer:" + id + ":" + slot));
        TenantScope.apply(jdbc, tenantId);
    }

    private void resolve(UUID entryId, String status, String by, String reason, UUID appointmentId) {
        jdbc.sql("""
            UPDATE waitlist_entry SET status = ?, resolved_at = ?, resolved_by = ?, resolve_reason = ?, appointment_id = ?,
                   version = version + 1 WHERE id = ?""")
            .params(status, Timestamp.from(clock.instant()), by, reason, appointmentId, entryId).update();
        jdbc.sql("UPDATE waitlist_offer_timer SET done = true WHERE entry_id = ?").param(entryId).update();
    }

    // ================================================================ EC-11: moving to another doctor (DEV-027)

    record MoveCounts(int moved, int waitlisted) {}

    /**
     * Called by TokenQueue.moveSession in its transaction. Each BOOKED appointment of {@code from} is re-booked in
     * {@code to} (source MOVED): the same time if that slot is free, else the next free slot after it (never earlier:
     * the patient planned for their time); with none, the patient joins {@code to}'s waitlist. The old appointment is cancelled with the reason. The
     * waitlist of {@code from} joins {@code to}'s, after them. Each patient is told once ({@code told} is shared with
     * the token moves).
     */
    MoveCounts moveBookedInScope(CurrentUser user, ScheduleDtos.Session from, ScheduleDtos.Session to, String reason, Set<UUID> told) {
        TenantScope.apply(jdbc, user.tenantId());
        sweepInScope(user.tenantId());
        String why = "Moved to " + to.doctorName() + ": " + reason;
        if (why.length() > 300) why = why.substring(0, 300);
        int moved = 0, waitlisted = 0;
        List<Appointment> booked = jdbc.sql(SELECT + " WHERE a.session_key = ? AND a.status = 'BOOKED' ORDER BY a.slot_start")
            .param(from.key()).query((rs, n) -> appointment(rs, rs.getString("doctor_name"))).list();
        for (var a : booked) {
            TenantScope.apply(jdbc, user.tenantId());
            jdbc.sql("""
                UPDATE appointment SET status = 'CANCELLED', cancelled_at = ?, cancelled_by = ?, cancel_reason = ?, version = version + 1
                 WHERE id = ?""").params(Timestamp.from(clock.instant()), user.userId(), why, a.id()).update();
            LocalDateTime slot = freeSlot(user.tenantId(), to, a.slotStart());
            UUID newId = null;
            if (slot != null) {
                try { newId = bookInScope(user, to, slot, a.patientId(), Source.MOVED, a.note(), null, false); }
                catch (UserError e) { if (!e.code().equals("already-booked")) throw e; }
            }
            TenantScope.apply(jdbc, user.tenantId());
            audit.record("appointment.moved", "appointment", a.id(), from.facilityId(),
                Map.of("to", to.key(), "slot", slot == null ? "" : slot.toString(), "newAppointment", newId == null ? "" : newId.toString()));
            var p = patients.contact(user.tenantId(), a.patientId()).orElse(null);
            if (newId != null) {
                moved++;
                if (p != null && p.phone() != null && told.add(a.patientId()))
                    message(user.tenantId(), p, "opd.appointment_moved", to.doctorName(), slot, Map.of(), "moved:" + from.key() + ":" + a.patientId());
            } else if (slot == null) {
                if (toWaitlist(user, to, a.patientId(), "Moved from " + from.doctorName())) waitlisted++;
                if (p != null && p.phone() != null && told.add(a.patientId()))
                    message(user.tenantId(), p, "opd.moved_waitlist", to.doctorName(), to.start(), Map.of(), "moved:" + from.key() + ":" + a.patientId());
            }
        }
        TenantScope.apply(jdbc, user.tenantId());
        for (var w : waitlist(from.key())) {
            if (w.status() != WaitStatus.WAITING && w.status() != WaitStatus.OFFERED) continue;
            resolve(w.id(), "REMOVED", user.userId(), why, null);
            if (toWaitlist(user, to, w.patientId(), "Moved from " + from.doctorName())) {
                var p = patients.contact(user.tenantId(), w.patientId()).orElse(null);
                if (p != null && p.phone() != null && told.add(w.patientId()))
                    message(user.tenantId(), p, "opd.moved_waitlist", to.doctorName(), to.start(), Map.of(), "moved:" + from.key() + ":" + w.patientId());
            }
            TenantScope.apply(jdbc, user.tenantId());
        }
        return new MoveCounts(moved, waitlisted);
    }

    /** The same time if free, else the next free future slot after it; null when none. */
    private LocalDateTime freeSlot(UUID tenantId, ScheduleDtos.Session to, LocalDateTime wanted) {
        TenantScope.apply(jdbc, tenantId);
        if (to.status() != SessionCalendar.Status.OPEN) return null;
        int booked = jdbc.sql("SELECT count(*) FROM appointment WHERE session_key = ? AND status <> 'CANCELLED'").param(to.key())
            .query(Integer.class).single();
        if (to.maxPatients() != null && booked >= to.maxPatients()) return null;
        Set<LocalDateTime> taken = new HashSet<>(jdbc.sql("SELECT slot_start FROM appointment WHERE session_key = ? AND status <> 'CANCELLED'")
            .param(to.key()).query(LocalDateTime.class).list());
        taken.addAll(jdbc.sql("SELECT offer_slot_start FROM waitlist_entry WHERE session_key = ? AND status = 'OFFERED'")
            .param(to.key()).query(LocalDateTime.class).list());
        LocalDateTime now = now();
        List<LocalDateTime> free = to.slots().stream().filter(t -> !t.isBefore(now) && !taken.contains(t)).toList();
        return free.stream().filter(t -> !t.isBefore(wanted)).findFirst().orElse(null);
    }

    private boolean toWaitlist(CurrentUser user, ScheduleDtos.Session to, UUID patientId, String note) {
        TenantScope.apply(jdbc, user.tenantId());
        try {
            jdbc.sql("""
                INSERT INTO waitlist_entry (id, tenant_id, facility_id, doctor_id, patient_id, session_key, session_date, note, created_at, created_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(Ids.newId(), user.tenantId(), to.facilityId(), to.doctorId(), patientId, to.key(), to.date(), note,
                    Timestamp.from(clock.instant()), user.userId()).update();
            return true;
        } catch (DuplicateKeyException e) {
            return false;                                                   // already waiting there
        }
    }

    // ================================================================ helpers

    private ScheduleDtos.Session session(CurrentUser user, String key) {
        var s = schedules.sessionByKey(user.tenantId(), key)
            .orElseThrow(() -> new UserError("session-not-found", "That session was not found."));
        TenantScope.apply(jdbc, user.tenantId());
        return s;
    }

    private void message(UUID tenantId, PatientRegistry.Contact p, String template, String doctor, LocalDateTime slot,
                         Map<String, String> extra, String dedup) {
        TenantScope.apply(jdbc, tenantId);
        String hospital = jdbc.sql("SELECT name FROM tenant WHERE id = ?").param(tenantId).query(String.class).optional().orElse("AmraCare");
        var params = new HashMap<String, String>(extra);
        params.put("hospital", hospital);
        params.put("doctor", doctor);
        params.put("date", slot.format(DATE));
        params.put("time", slot.format(TIME));
        notifications.send(new NotificationRequest(tenantId, p.id(), p.phone(), Lang.of(p.language().name()), template, params, dedup));
        TenantScope.apply(jdbc, tenantId);
    }

    private static final String SELECT = """
        SELECT a.*, p.full_name AS patient_name, p.mrn AS patient_number, p.phone AS patient_phone, d.full_name AS doctor_name,
               (SELECT t.number FROM queue_token t WHERE t.appointment_id = a.id AND t.session_key = a.session_key
                 ORDER BY t.issued_at DESC LIMIT 1) AS token_number
          FROM appointment a JOIN patient p ON p.id = a.patient_id JOIN doctor d ON d.id = a.doctor_id""";

    private Appointment appointment(UUID id) {
        return jdbc.sql(SELECT + " WHERE a.id = ?").param(id).query((rs, n) -> appointment(rs, rs.getString("doctor_name"))).optional()
            .orElseThrow(() -> new UserError("appointment-not-found", "That appointment was not found."));
    }

    private static Appointment appointment(ResultSet rs, String doctorName) throws SQLException {
        Status status = Status.valueOf(rs.getString("status"));
        Boolean onTime = (Boolean) rs.getObject("arrived_on_time");
        return new Appointment(rs.getObject("id", UUID.class), rs.getString("session_key"), rs.getObject("session_date", LocalDate.class),
            rs.getObject("slot_start", LocalDateTime.class), rs.getInt("slot_minutes"), rs.getObject("doctor_id", UUID.class), doctorName,
            rs.getObject("facility_id", UUID.class), rs.getObject("patient_id", UUID.class), rs.getString("patient_name"),
            rs.getString("patient_number"), rs.getString("patient_phone"), Source.valueOf(rs.getString("source")), status,
            rs.getString("note"), rs.getTimestamp("booked_at").toInstant(), instant(rs, "arrived_at"), onTime,
            onTime == null ? null : onTime ? JoinsAs.BOOKED : JoinsAs.WALK_IN, instant(rs, "cancelled_at"),
            rs.getString("cancel_reason"), rs.getInt("version"), (Integer) rs.getObject("token_number"));
    }

    private List<WaitlistEntry> waitlist(String key) {
        var rows = jdbc.sql(WAIT_SELECT + " WHERE w.session_key = ? ORDER BY w.created_at, w.id").param(key)
            .query((rs, n) -> waitEntry(rs, null)).list();
        List<WaitlistEntry> out = new ArrayList<>();
        int pos = 0;
        for (var w : rows) {
            Integer position = w.status() == WaitStatus.WAITING || w.status() == WaitStatus.OFFERED ? ++pos : null;
            out.add(new WaitlistEntry(w.id(), w.sessionKey(), w.patientId(), w.patientName(), w.patientNumber(), w.patientPhone(),
                w.status(), position, w.createdAt(), w.offerSlotStart(), w.offerExpiresAt(), w.appointmentId(), w.note(), w.resolveReason()));
        }
        return out;
    }

    private static final String WAIT_SELECT = """
        SELECT w.*, p.full_name AS patient_name, p.mrn AS patient_number, p.phone AS patient_phone
          FROM waitlist_entry w JOIN patient p ON p.id = w.patient_id""";

    private WaitlistEntry entry(UUID id) {
        return jdbc.sql(WAIT_SELECT + " WHERE w.id = ?").param(id).query((rs, n) -> waitEntry(rs, null)).optional()
            .orElseThrow(() -> new UserError("waitlist-entry-not-found", "That waitlist entry was not found."));
    }

    private static WaitlistEntry waitEntry(ResultSet rs, Integer position) throws SQLException {
        return new WaitlistEntry(rs.getObject("id", UUID.class), rs.getString("session_key"), rs.getObject("patient_id", UUID.class),
            rs.getString("patient_name"), rs.getString("patient_number"), rs.getString("patient_phone"),
            WaitStatus.valueOf(rs.getString("status")), position, rs.getTimestamp("created_at").toInstant(),
            rs.getObject("offer_slot_start", LocalDateTime.class), instant(rs, "offer_expires_at"),
            rs.getObject("appointment_id", UUID.class), rs.getString("note"), rs.getString("resolve_reason"));
    }

    private static Instant instant(ResultSet rs, String col) throws SQLException {
        Timestamp t = rs.getTimestamp(col);
        return t == null ? null : t.toInstant();
    }

    static String clean(String s) { return s == null ? "" : s.strip().replaceAll("\\s+", " "); }
    static String blankToNull(String s) { return s == null || s.isBlank() ? null : clean(s); }
}
