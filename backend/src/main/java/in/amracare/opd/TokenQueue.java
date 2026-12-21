package in.amracare.opd;

import in.amracare.audit.AuditLog;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.notification.NotificationRequest;
import in.amracare.notification.Notifications;
import in.amracare.opd.QueueDtos.*;
import in.amracare.patient.PatientRegistry;
import in.amracare.shared.Ids;
import in.amracare.shared.IstClock;
import in.amracare.shared.Lang;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;

/**
 * DEV-027 the OPD token queue (handbook 9j). One queue per session; every change takes the session's queue row lock
 * (SELECT … FOR UPDATE on queue_session), so two desks never get the same token number (EC-10) or call two patients
 * at once. Changes that depend on what the screen showed (next, back, jump, restart numbering) carry the queue
 * version and are refused with "queue-changed" when someone else changed the queue first.
 * <ul>
 *   <li>Order: by sort_key = arrival time; an on-time booked patient by the slot time (EC-14); an emergency at the
 *       front after other emergencies (EC-12).</li>
 *   <li>EC-12: after any change, a waiting patient pushed back by 2 or more places since they were last told is told
 *       again; anyone reaching {@code turn-near-ahead} gets "your turn is near" once.</li>
 *   <li>EC-65 (DEV-028): these two share one limit, one per phone per 10 minutes; a held-back message is weighed again
 *       at the next queue change after the window, so "your turn is near" is late at worst, never lost.</li>
 *   <li>EC-13: a called patient who is not there is put back after the next {@code recall-after} tokens; missed again,
 *       SKIPPED; still skipped when the session ends, NO_SHOW.</li>
 *   <li>EC-11: the doctor running late tells waiting and booked patients once per notice; moving the session to another
 *       doctor moves the line (new numbers, same order), re-books appointments and tells each patient once.</li>
 *   <li>EC-16: the queue belongs to the session, whose key carries the day it starts.</li>
 * </ul>
 * QUEUE_MANAGE at the session's branch for everything (moving a session also needs APPOINTMENT_MANAGE); every change
 * is audited.
 */
@Service
public class TokenQueue {
    private static final BigDecimal ONE = BigDecimal.ONE;
    private static final BigDecimal MIN_GAP = new BigDecimal("0.000002");

    private final JdbcClient jdbc;
    private final Schedules schedules;
    private final Appointments appointments;
    private final PatientRegistry patients;
    private final Notifications notifications;
    private final AuditLog audit;
    private final OpdProperties props;
    private final Clock clock;
    private final QueueEvents events;
    private final TokenLinks links;

    TokenQueue(JdbcClient jdbc, Schedules schedules, Appointments appointments, PatientRegistry patients,
               Notifications notifications, AuditLog audit, OpdProperties props, Clock clock, QueueEvents events, TokenLinks links) {
        this.jdbc = jdbc; this.schedules = schedules; this.appointments = appointments; this.patients = patients;
        this.notifications = notifications; this.audit = audit; this.props = props; this.clock = clock; this.events = events;
        this.links = links;
    }

    private LocalDateTime now() { return new IstClock(clock).now(); }

    /** queue_session row as locked or read. */
    private record State(int nextNumber, Integer lateMinutes, int lateCount, String movedTo, String moveReason, int version) {}

    /** One token row with what the screen needs. */
    private record Row(UUID id, int number, UUID patientId, String patientName, String patientNumber, Kind kind, TokenStatus status,
                       BigDecimal sortKey, boolean recalled, Integer notifiedAhead, boolean nearNotified, UUID appointmentId,
                       LocalDateTime slotStart, Instant issuedAt, Instant calledAt, Instant finishedAt, String note,
                       String cancelReason, Integer movedToNumber, int version) {
        Token token(Integer ahead) {
            return new Token(id, number, patientId, patientName, patientNumber, kind, status, ahead, recalled, appointmentId,
                slotStart, issuedAt, calledAt, finishedAt, note, cancelReason, movedToNumber, version);
        }
    }

    // ================================================================ reading

    @Transactional
    public QueueView view(CurrentUser user, String key) {
        var s = session(user, key);
        State st = state(user.tenantId(), s, false);
        return view(user.tenantId(), s, st);
    }

    /** Live updates: the stream starts with the current version. */
    @Transactional
    public SseEmitter subscribe(CurrentUser user, String key) {
        var s = session(user, key);
        State st = state(user.tenantId(), s, false);
        return events.subscribe(user.tenantId(), s.key(), st.version());
    }

    // ================================================================ issuing (EC-10, EC-12, EC-14)

    @Transactional
    public Token issue(CurrentUser user, NewToken in) { return issueAt(user, in, clock.instant()); }

    /** DEV-043: a token given on an offline counter, placed in line by when the patient arrived there. */
    @Transactional
    public Token issueAt(CurrentUser user, NewToken in, java.time.Instant arrivedAt) {
        var s = session(user, in.sessionKey());
        State st = state(user.tenantId(), s, true);
        String closed = closedReason(s, st);
        if (closed != null) throw closedError(closed, s);
        var p = patients.contact(user.tenantId(), in.patientId())
            .orElseThrow(() -> new UserError("patient-not-found", "That patient record was not found."));
        if (p.mergedInto() != null) throw new UserError("patient-merged", "This record was merged into another; give the token on that one.");
        TenantScope.apply(jdbc, user.tenantId());
        boolean emergency = Boolean.TRUE.equals(in.emergency());
        List<Row> waiting = rows(s.key(), "WAITING");
        BigDecimal key = emergency ? emergencyKey(waiting) : epoch(arrivedAt.isAfter(clock.instant()) ? clock.instant() : arrivedAt);
        UUID id = insertToken(user, s, in.patientId(), null, emergency ? Kind.EMERGENCY : Kind.WALK_IN, key, blankToNull(in.note()));
        int number = jdbc.sql("SELECT number FROM queue_token WHERE id = ?").param(id).query(Integer.class).single();
        audit.record("token.issued", "queue_token", id, s.facilityId(),
            Map.of("session", s.key(), "number", number, "patient", in.patientId().toString(), "kind", emergency ? "EMERGENCY" : "WALK_IN"));
        if (!Boolean.FALSE.equals(in.tellPatient()) && p.phone() != null)   // DEV-047: with the link to the live status page
            send(user.tenantId(), p, "opd.token_live", Map.of("token", String.valueOf(number), "doctor", s.doctorName(),
                "link", links.create(user.tenantId(), id, s.date())), "token-issued:" + id);
        afterChange(user.tenantId(), s, id);
        return token(id);
    }

    /**
     * EC-14, called by Appointments.checkIn in its transaction: on time → BOOKED, placed by the slot time; late → a
     * walk-in placed by arrival. No token (null) when the session is not open, has ended or was moved.
     */
    Integer issueForArrival(CurrentUser user, UUID appointmentId, String sessionKey, UUID patientId, LocalDateTime slot, boolean onTime) {
        var s = schedules.sessionByKey(user.tenantId(), sessionKey).orElse(null);
        if (s == null || !user.facilityIds().contains(s.facilityId())) return null;
        TenantScope.apply(jdbc, user.tenantId());
        State st = state(user.tenantId(), s, true);
        String closed = closedReason(s, st);
        if (closed != null && !closed.equals("not-yet-open")) return null;
        if (jdbc.sql("SELECT count(*) FROM queue_token WHERE session_key = ? AND patient_id = ? AND status IN ('WAITING','CALLED','SKIPPED')")
                .params(s.key(), patientId).query(Integer.class).single() > 0) return null;
        BigDecimal key = onTime ? epoch(slot.atZone(IstClock.IST).toInstant()) : epoch(clock.instant());
        UUID id = insertToken(user, s, patientId, appointmentId, onTime ? Kind.BOOKED : Kind.WALK_IN, key, null);
        int number = jdbc.sql("SELECT number FROM queue_token WHERE id = ?").param(id).query(Integer.class).single();
        audit.record("token.issued", "queue_token", id, s.facilityId(),
            Map.of("session", s.key(), "number", number, "patient", patientId.toString(), "kind", onTime ? "BOOKED" : "WALK_IN",
                "appointment", appointmentId.toString()));
        afterChange(user.tenantId(), s, id);
        return number;
    }

    // ================================================================ moving the line

    /** Forward: the patient with the doctor is done; the first in line is called. */
    @Transactional
    public QueueView next(CurrentUser user, QueueAction in) {
        var s = session(user, in.sessionKey());
        State st = locked(user, s, in.version());
        Row current = called(s.key());
        List<Row> waiting = rows(s.key(), "WAITING");
        if (current == null && waiting.isEmpty()) throw new UserError("queue-empty", "Nobody is waiting.");
        if (current != null) finish(user, current.id());
        Row nextUp = waiting.isEmpty() ? null : waiting.getFirst();
        if (nextUp != null) call(user, nextUp.id());
        audit.record("queue.next", "queue_session", null, s.facilityId(), auditMap(s,
            "done", current == null ? "" : current.number(), "called", nextUp == null ? "" : nextUp.number()));
        afterChange(user.tenantId(), s, null);
        return view(user.tenantId(), s, state(user.tenantId(), s, false));
    }

    /** Back: undo the last call. The patient now called returns to the front; the one finished last is called again. */
    @Transactional
    public QueueView back(CurrentUser user, QueueAction in) {
        var s = session(user, in.sessionKey());
        locked(user, s, in.version());
        Row current = called(s.key());
        Row lastDone = jdbc.sql(ROW_SELECT + " WHERE t.session_key = ? AND t.status = 'DONE' ORDER BY t.finished_at DESC, t.number DESC LIMIT 1")
            .param(s.key()).query((rs, n) -> row(rs)).optional().orElse(null);
        if (current == null && lastDone == null) throw new UserError("nothing-to-undo", "There is no call to undo.");
        if (current != null) {
            List<Row> waiting = rows(s.key(), "WAITING");
            BigDecimal front = waiting.isEmpty() ? epoch(clock.instant()) : waiting.getFirst().sortKey().subtract(ONE);
            jdbc.sql("UPDATE queue_token SET status = 'WAITING', sort_key = ?, called_at = NULL, called_by = NULL, version = version + 1 WHERE id = ?")
                .params(front, current.id()).update();
        }
        if (lastDone != null) {
            jdbc.sql("""
                UPDATE queue_token SET status = 'CALLED', called_at = ?, called_by = ?, finished_at = NULL, finished_by = NULL,
                       version = version + 1 WHERE id = ?""")
                .params(Timestamp.from(clock.instant()), user.userId(), lastDone.id()).update();
        }
        audit.record("queue.back", "queue_session", null, s.facilityId(), auditMap(s,
            "returned", current == null ? "" : current.number(), "called", lastDone == null ? "" : lastDone.number()));
        afterChange(user.tenantId(), s, null);
        return view(user.tenantId(), s, state(user.tenantId(), s, false));
    }

    /** Jump to a token number: the patient with the doctor is done and that token is called; the others keep their places. */
    @Transactional
    public QueueView jump(CurrentUser user, JumpTo in) {
        var s = session(user, in.sessionKey());
        locked(user, s, in.version());
        Row target = jdbc.sql(ROW_SELECT + " WHERE t.session_key = ? AND t.number = ?").params(s.key(), in.number())
            .query((rs, n) -> row(rs)).optional()
            .orElseThrow(() -> new UserError("token-not-found", "There is no token " + in.number() + " in this session."));
        if (target.status() != TokenStatus.WAITING && target.status() != TokenStatus.SKIPPED)
            throw new UserError("token-not-waiting", "Token " + in.number() + " is not waiting.");
        Row current = called(s.key());
        if (current != null) finish(user, current.id());
        call(user, target.id());
        audit.record("queue.jumped", "queue_session", null, s.facilityId(), auditMap(s,
            "done", current == null ? "" : current.number(), "called", target.number()));
        afterChange(user.tenantId(), s, null);
        return view(user.tenantId(), s, state(user.tenantId(), s, false));
    }

    /** EC-13: the called patient is not there. Put back after the next tokens (first time) or skipped; the next is called. */
    @Transactional
    public QueueView skip(CurrentUser user, UUID tokenId) {
        var s = sessionOfToken(user, tokenId);
        locked(user, s, null);
        Row t = tokenRow(tokenId);
        if (t.status() != TokenStatus.CALLED) throw new UserError("not-called", "Only the patient who was called can be marked as missed.");
        if (!t.recalled()) {
            BigDecimal key = afterNext(rows(s.key(), "WAITING"), props.recallAfter());
            jdbc.sql("""
                UPDATE queue_token SET status = 'WAITING', recalled = true, sort_key = ?, called_at = NULL, called_by = NULL,
                       version = version + 1 WHERE id = ?""").params(key, tokenId).update();
        } else {
            jdbc.sql("UPDATE queue_token SET status = 'SKIPPED', finished_at = ?, finished_by = ?, version = version + 1 WHERE id = ?")
                .params(Timestamp.from(clock.instant()), user.userId(), tokenId).update();
        }
        List<Row> waiting = rows(s.key(), "WAITING");
        Row nextUp = waiting.stream().filter(w -> !w.id().equals(tokenId)).findFirst().orElse(null);
        if (nextUp != null) call(user, nextUp.id());
        audit.record("queue.skipped", "queue_token", tokenId, s.facilityId(), auditMap(s,
            "number", t.number(), "putBack", !t.recalled(), "called", nextUp == null ? "" : nextUp.number()));
        afterChange(user.tenantId(), s, null);
        return view(user.tenantId(), s, state(user.tenantId(), s, false));
    }

    /** A skipped patient turned up: back in line after the next tokens. */
    @Transactional
    public QueueView putBack(CurrentUser user, UUID tokenId) {
        var s = sessionOfToken(user, tokenId);
        locked(user, s, null);
        Row t = tokenRow(tokenId);
        if (t.status() != TokenStatus.SKIPPED) throw new UserError("not-skipped", "Only a skipped token can be put back in line.");
        BigDecimal key = afterNext(rows(s.key(), "WAITING"), props.recallAfter());
        jdbc.sql("""
            UPDATE queue_token SET status = 'WAITING', recalled = true, sort_key = ?, finished_at = NULL, finished_by = NULL,
                   near_notified = false, version = version + 1 WHERE id = ?""").params(key, tokenId).update();
        audit.record("queue.put-back", "queue_token", tokenId, s.facilityId(), auditMap(s, "number", t.number()));
        afterChange(user.tenantId(), s, null);
        return view(user.tenantId(), s, state(user.tenantId(), s, false));
    }

    /** One place up or down in line. */
    @Transactional
    public QueueView move(CurrentUser user, UUID tokenId, MoveToken in) {
        var s = sessionOfToken(user, tokenId);
        locked(user, s, null);
        Row t = tokenRow(tokenId);
        if (t.status() != TokenStatus.WAITING) throw new UserError("not-waiting", "Only a waiting token can be moved.");
        List<Row> waiting = rows(s.key(), "WAITING");
        int i = indexOf(waiting, tokenId);
        int j = in.direction() == Direction.UP ? i - 1 : i + 1;
        if (j < 0 || j >= waiting.size()) throw new UserError("cannot-move", in.direction() == Direction.UP ? "It is already first." : "It is already last.");
        Row other = waiting.get(j);
        jdbc.sql("UPDATE queue_token SET sort_key = ?, version = version + 1 WHERE id = ?").params(other.sortKey(), t.id()).update();
        jdbc.sql("UPDATE queue_token SET sort_key = ?, version = version + 1 WHERE id = ?").params(t.sortKey(), other.id()).update();
        audit.record("queue.reordered", "queue_token", tokenId, s.facilityId(), auditMap(s, "number", t.number(), "direction", in.direction().name()));
        afterChange(user.tenantId(), s, null);
        return view(user.tenantId(), s, state(user.tenantId(), s, false));
    }

    @Transactional
    public QueueView cancel(CurrentUser user, UUID tokenId, CancelToken in) {
        var s = sessionOfToken(user, tokenId);
        locked(user, s, null);
        Row t = tokenRow(tokenId);
        if (t.status() != TokenStatus.WAITING && t.status() != TokenStatus.CALLED && t.status() != TokenStatus.SKIPPED)
            throw new UserError("token-finished", "This token is already finished.");
        jdbc.sql("""
            UPDATE queue_token SET status = 'CANCELLED', cancel_reason = ?, finished_at = ?, finished_by = ?, version = version + 1
             WHERE id = ?""").params(in.reason().strip(), Timestamp.from(clock.instant()), user.userId(), tokenId).update();
        audit.record("token.cancelled", "queue_token", tokenId, s.facilityId(), auditMap(s, "number", t.number(), "reason", in.reason().strip()));
        afterChange(user.tenantId(), s, null);
        return view(user.tenantId(), s, state(user.tenantId(), s, false));
    }

    /** The next token gets this number (one not used yet in this session); later ones count up from it. */
    @Transactional
    public QueueView restartNumbering(CurrentUser user, RestartNumbering in) {
        var s = session(user, in.sessionKey());
        State st = locked(user, s, in.version());
        if (jdbc.sql("SELECT count(*) FROM queue_token WHERE session_key = ? AND number = ?").params(s.key(), in.from()).query(Integer.class).single() > 0)
            throw new UserError("token-number-used", "Token " + in.from() + " is already used in this session. Choose a number not given yet.");
        jdbc.sql("UPDATE queue_session SET next_number = ? WHERE session_key = ?").params(in.from(), s.key()).update();
        audit.record("queue.numbering-restarted", "queue_session", null, s.facilityId(), auditMap(s, "from", in.from(), "was", st.nextNumber()));
        afterChange(user.tenantId(), s, null);
        return view(user.tenantId(), s, state(user.tenantId(), s, false));
    }

    // ================================================================ EC-11: doctor late or absent

    @Transactional
    public LateResult late(CurrentUser user, DoctorLate in) {
        var s = session(user, in.sessionKey());
        locked(user, s, null);
        int count = jdbc.sql("UPDATE queue_session SET late_minutes = ?, late_count = late_count + 1 WHERE session_key = ? RETURNING late_count")
            .params(in.minutes(), s.key()).query(Integer.class).single();
        int told = 0;
        if (!Boolean.FALSE.equals(in.tellPatients())) {
            Set<UUID> people = new LinkedHashSet<>();
            jdbc.sql("SELECT patient_id FROM queue_token WHERE session_key = ? AND status IN ('WAITING','CALLED') ORDER BY sort_key")
                .param(s.key()).query(UUID.class).list().forEach(people::add);
            jdbc.sql("SELECT patient_id FROM appointment WHERE session_key = ? AND status = 'BOOKED' ORDER BY slot_start")
                .param(s.key()).query(UUID.class).list().forEach(people::add);
            for (UUID pid : people) {
                var p = patients.contact(user.tenantId(), pid).orElse(null);
                if (p == null || p.phone() == null) continue;
                send(user.tenantId(), p, "opd.doctor_late", Map.of("doctor", s.doctorName(), "minutes", String.valueOf(in.minutes())),
                    "late:" + s.key() + ":" + count + ":" + pid);
                told++;
            }
            TenantScope.apply(jdbc, user.tenantId());
        }
        audit.record("queue.doctor-late", "queue_session", null, s.facilityId(), auditMap(s, "minutes", in.minutes(), "told", told));
        afterChange(user.tenantId(), s, null);
        return new LateResult(view(user.tenantId(), s, state(user.tenantId(), s, false)), told);
    }

    /**
     * The doctor cannot see the session: the line moves to another session the same day at the same branch, in the
     * same order (each gets a new number there), and booked appointments are re-booked there (same time if free, else
     * the next free slot after it; with none, onto that session's waitlist, which gets freed slots first). Every
     * patient is told once.
     */
    @Transactional
    public MoveResult moveSession(CurrentUser user, MoveSession in) {
        var from = session(user, in.sessionKey());
        var to = schedules.sessionByKey(user.tenantId(), in.toSessionKey())
            .orElseThrow(() -> new UserError("session-not-found", "The other session was not found."));
        TenantScope.apply(jdbc, user.tenantId());
        Access.require(user, Permission.APPOINTMENT_MANAGE, from.facilityId());
        if (to.key().equals(from.key())) throw new UserError("same-session", "Choose another doctor's session.");
        if (!to.facilityId().equals(from.facilityId()) || !to.date().equals(from.date()))
            throw new UserError("move-target-invalid", "Move to a session on the same day at the same branch.");
        if (to.status() != SessionCalendar.Status.OPEN || !now().isBefore(to.end()))
            throw new UserError("move-target-closed", "That session is not open or has already ended.");
        // lock both queues, always in the same order, so two moves at once cannot deadlock
        boolean fromFirst = from.key().compareTo(to.key()) < 0;
        State fromState = fromFirst ? locked(user, from, null) : null;
        State toState = state(user.tenantId(), to, true);
        if (!fromFirst) fromState = locked(user, from, null);
        if (fromState.movedTo() != null) throw new UserError("queue-moved", "This queue was already moved.");
        if (toState.movedTo() != null) throw new UserError("move-target-closed", "That session's queue was moved too.");
        String reason = in.reason().strip();

        Set<UUID> told = new HashSet<>();
        int tokens = 0;
        for (Row t : jdbc.sql(ROW_SELECT + " WHERE t.session_key = ? AND t.status IN ('WAITING','CALLED','SKIPPED') ORDER BY t.sort_key, t.number")
                .param(from.key()).query((rs, n) -> row(rs)).list()) {
            UUID existing = jdbc.sql("SELECT id FROM queue_token WHERE session_key = ? AND patient_id = ? AND status IN ('WAITING','CALLED','SKIPPED')")
                .params(to.key(), t.patientId()).query(UUID.class).optional().orElse(null);
            UUID target = existing != null ? existing
                : insertToken(user, to, t.patientId(), t.appointmentId(), t.kind(), t.sortKey(), t.note());
            jdbc.sql("UPDATE queue_token SET status = 'MOVED', moved_to_token = ?, finished_at = ?, finished_by = ?, version = version + 1 WHERE id = ?")
                .params(target, Timestamp.from(clock.instant()), user.userId(), t.id()).update();
            tokens++;
            int number = jdbc.sql("SELECT number FROM queue_token WHERE id = ?").param(target).query(Integer.class).single();
            var p = patients.contact(user.tenantId(), t.patientId()).orElse(null);
            if (p != null && p.phone() != null && told.add(t.patientId()))
                send(user.tenantId(), p, "opd.token_moved", Map.of("doctor", to.doctorName(), "token", String.valueOf(number)),
                    "moved:" + from.key() + ":" + t.patientId());
            TenantScope.apply(jdbc, user.tenantId());
        }
        var counts = appointments.moveBookedInScope(user, from, to, reason, told);
        TenantScope.apply(jdbc, user.tenantId());
        jdbc.sql("UPDATE queue_session SET moved_to = ?, move_reason = ? WHERE session_key = ?").params(to.key(), reason, from.key()).update();
        audit.record("queue.moved", "queue_session", null, from.facilityId(), Map.of("session", from.key(), "to", to.key(),
            "reason", reason, "tokens", tokens, "appointments", counts.moved(), "waitlisted", counts.waitlisted(), "told", told.size()));
        afterChange(user.tenantId(), to, null);
        afterChange(user.tenantId(), from, null);
        return new MoveResult(view(user.tenantId(), from, state(user.tenantId(), from, false)), tokens, counts.moved(),
            counts.waitlisted(), told.size());
    }

    // ================================================================ DEV-029 for the clinical module

    /** A token as other modules see it (no names: they look the patient up themselves). */
    public record LineupToken(UUID id, int number, UUID patientId, QueueDtos.Kind kind, QueueDtos.TokenStatus status,
                              Integer ahead, Instant calledAt) {}
    public record Lineup(ScheduleDtos.Session session, int queueVersion, List<LineupToken> tokens) {}

    /**
     * The tokens with the doctor, waiting (in order) and skipped, for triage and the doctor's screen. No permission
     * check: the caller has checked its own (VITALS_WRITE or PATIENT_READ_CLINICAL at the session's branch). Reads only.
     */
    public Optional<Lineup> lineup(UUID tenantId, String sessionKey) {
        var s = schedules.sessionByKey(tenantId, sessionKey).orElse(null);
        if (s == null) return Optional.empty();
        TenantScope.apply(jdbc, tenantId);
        int version = jdbc.sql("SELECT version FROM queue_session WHERE session_key = ?").param(s.key()).query(Integer.class).optional().orElse(0);
        List<LineupToken> out = new ArrayList<>();
        int ahead = 0;
        for (Row r : jdbc.sql(ROW_SELECT + " WHERE t.session_key = ? AND t.status IN ('CALLED','WAITING','SKIPPED') ORDER BY t.sort_key, t.number")
                .param(s.key()).query((rs, n) -> row(rs)).list()) {
            Integer a = r.status() == TokenStatus.WAITING ? ahead++ : null;
            out.add(new LineupToken(r.id(), r.number(), r.patientId(), r.kind(), r.status(), a, r.calledAt()));
        }
        out.sort(Comparator.comparingInt((LineupToken t) -> switch (t.status()) { case CALLED -> 0; case WAITING -> 1; default -> 2; }));
        return Optional.of(new Lineup(s, version, out));
    }

    /** The token's session and patient, for linking a reading to the visit. Empty if not found in this hospital. */
    public Optional<LineupToken> token(UUID tenantId, UUID tokenId) {
        TenantScope.apply(jdbc, tenantId);
        return jdbc.sql(ROW_SELECT + " WHERE t.id = ?").param(tokenId).query((rs, n) -> row(rs)).optional()
            .map(r -> new LineupToken(r.id(), r.number(), r.patientId(), r.kind(), r.status(), null, r.calledAt()));
    }

    /** The session a token belongs to. */
    public Optional<String> sessionKeyOfToken(UUID tenantId, UUID tokenId) {
        TenantScope.apply(jdbc, tenantId);
        return jdbc.sql("SELECT session_key FROM queue_token WHERE id = ?").param(tokenId).query(String.class).optional();
    }

    // ================================================================ DEV-028 waiting-room display

    /**
     * One line of a waiting-room board: numbers only. Reads without creating the queue row; null for a session whose
     * queue was never used and that has ended.
     */
    DisplayDtos.BoardLine boardLine(UUID tenantId, ScheduleDtos.Session s, LocalDateTime now) {
        TenantScope.apply(jdbc, tenantId);
        var st = jdbc.sql("SELECT late_minutes, moved_to FROM queue_session WHERE session_key = ?").param(s.key())
            .query((rs, n) -> new Object[]{rs.getObject("late_minutes"), rs.getString("moved_to")}).optional().orElse(null);
        if (st == null && !now.isBefore(s.end())) return null;
        record Num(int number, String status, Instant calledAt) {}
        List<Num> live = jdbc.sql("""
                SELECT number, status, called_at FROM queue_token WHERE session_key = ? AND status IN ('CALLED','WAITING')
                 ORDER BY sort_key, number""").param(s.key())
            .query((rs, n) -> new Num(rs.getInt(1), rs.getString(2), rs.getTimestamp(3) == null ? null : rs.getTimestamp(3).toInstant()))
            .list();
        Num called = live.stream().filter(x -> x.status().equals("CALLED")).findFirst().orElse(null);
        List<Integer> waiting = live.stream().filter(x -> x.status().equals("WAITING")).map(Num::number).toList();
        if (called == null && waiting.isEmpty() && !now.isBefore(s.end())) return null;
        String movedTo = st == null ? null : (String) st[1];
        String movedDoctor = movedTo == null ? null : schedules.sessionByKey(tenantId, movedTo).map(ScheduleDtos.Session::doctorName).orElse(null);
        TenantScope.apply(jdbc, tenantId);
        return new DisplayDtos.BoardLine(s.key(), s.doctorName(), s.specialty(), s.room(), s.start(), s.end(),
            called == null ? null : called.number(), called == null ? null : called.calledAt(),
            waiting.subList(0, Math.min(6, waiting.size())), waiting.size(), st == null ? null : (Integer) st[0], movedDoctor,
            movedTo != null || !now.isBefore(s.end()));
    }

    // ================================================================ internals

    private ScheduleDtos.Session session(CurrentUser user, String key) {
        var s = schedules.sessionByKey(user.tenantId(), key)
            .orElseThrow(() -> new UserError("session-not-found", "That session was not found."));
        Access.require(user, Permission.QUEUE_MANAGE, s.facilityId());
        TenantScope.apply(jdbc, user.tenantId());
        return s;
    }

    private ScheduleDtos.Session sessionOfToken(CurrentUser user, UUID tokenId) {
        TenantScope.apply(jdbc, user.tenantId());
        return session(user, sessionKeyOf(tokenId));
    }

    private String sessionKeyOf(UUID tokenId) {
        return jdbc.sql("SELECT session_key FROM queue_token WHERE id = ?").param(tokenId).query(String.class).optional()
            .orElseThrow(() -> new UserError("token-not-found", "That token was not found."));
    }

    /** The queue row (created on first use); with lock, held until the transaction ends. Ends no-shows after the session. */
    private State state(UUID tenantId, ScheduleDtos.Session s, boolean lock) {
        TenantScope.apply(jdbc, tenantId);
        jdbc.sql("""
            INSERT INTO queue_session (tenant_id, session_key, session_date, facility_id, doctor_id) VALUES (?, ?, ?, ?, ?)
            ON CONFLICT (tenant_id, session_key) DO NOTHING""")
            .params(tenantId, s.key(), s.date(), s.facilityId(), s.doctorId()).update();
        State st = jdbc.sql("SELECT * FROM queue_session WHERE session_key = ?" + (lock ? " FOR UPDATE" : "")).param(s.key())
            .query((rs, n) -> new State(rs.getInt("next_number"), (Integer) rs.getObject("late_minutes"), rs.getInt("late_count"),
                rs.getString("moved_to"), rs.getString("move_reason"), rs.getInt("version"))).single();
        if (!now().isBefore(s.end())) {                       // EC-13: still skipped when the session is over = no-show
            int n = jdbc.sql("UPDATE queue_token SET status = 'NO_SHOW', version = version + 1 WHERE session_key = ? AND status = 'SKIPPED'")
                .param(s.key()).update();
            if (n > 0) {
                int v = bump(tenantId, s.key());
                events.changed(tenantId, s.key(), v);
                st = new State(st.nextNumber(), st.lateMinutes(), st.lateCount(), st.movedTo(), st.moveReason(), v);
            }
        }
        return st;
    }

    private State locked(CurrentUser user, ScheduleDtos.Session s, Integer expectedVersion) {
        State st = state(user.tenantId(), s, true);
        if (expectedVersion != null && expectedVersion != st.version())
            throw new UserError("queue-changed", "The queue was changed on another screen. Check it and try again.");
        return st;
    }

    private String closedReason(ScheduleDtos.Session s, State st) {
        if (st.movedTo() != null) return "queue-moved";
        if (s.status() != SessionCalendar.Status.OPEN) return "session-closed";
        LocalDateTime now = now();
        if (!now.isBefore(s.end())) return "session-ended";
        if (now.isBefore(s.start().minus(props.tokenOpensBefore()))) return "not-yet-open";
        return null;
    }

    private UserError closedError(String reason, ScheduleDtos.Session s) {
        return switch (reason) {
            case "queue-moved" -> new UserError("queue-moved", "This session's patients were moved to another doctor.");
            case "session-closed" -> new UserError("session-closed", "This session is not open" + (s.reason() == null ? "." : ": " + s.reason()));
            case "session-ended" -> new UserError("session-ended", "This session has ended.");
            default -> new UserError("not-yet-open", "Tokens for this session can be given from "
                + s.start().minus(props.tokenOpensBefore()).toLocalTime() + ".");
        };
    }

    /** EC-10: the next unused number under the queue row lock. */
    private int takeNumber(String key) {
        int from = jdbc.sql("SELECT next_number FROM queue_session WHERE session_key = ?").param(key).query(Integer.class).single();
        Integer n = jdbc.sql("""
            SELECT min(n) FROM generate_series(?::int, 9999) AS n
             WHERE NOT EXISTS (SELECT 1 FROM queue_token t WHERE t.session_key = ? AND t.number = n)""")
            .params(from, key).query(Integer.class).optional().orElse(null);
        if (n == null) throw new UserError("numbers-used-up", "No token numbers are left after " + from + ". Restart numbering from an unused number.");
        jdbc.sql("UPDATE queue_session SET next_number = ? WHERE session_key = ?").params(Math.min(n + 1, 9999), key).update();
        return n;
    }

    private UUID insertToken(CurrentUser user, ScheduleDtos.Session s, UUID patientId, UUID appointmentId, Kind kind, BigDecimal key, String note) {
        int number = takeNumber(s.key());
        UUID id = Ids.newId();
        try {
            jdbc.sql("""
                INSERT INTO queue_token (id, tenant_id, facility_id, doctor_id, session_key, session_date, number, patient_id,
                                         appointment_id, kind, sort_key, note, issued_at, issued_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(id, user.tenantId(), s.facilityId(), s.doctorId(), s.key(), s.date(), number, patientId, appointmentId,
                    kind.name(), key, note, Timestamp.from(clock.instant()), user.userId())
                .update();
        } catch (DuplicateKeyException e) {
            throw new UserError("already-in-queue", "This patient already has a token in this session.");
        }
        return id;
    }

    private void call(CurrentUser user, UUID tokenId) {
        jdbc.sql("""
            UPDATE queue_token SET status = 'CALLED', called_at = ?, called_by = ?, finished_at = NULL, finished_by = NULL,
                   version = version + 1 WHERE id = ?""")
            .params(Timestamp.from(clock.instant()), user.userId(), tokenId).update();
    }

    private void finish(CurrentUser user, UUID tokenId) {
        jdbc.sql("UPDATE queue_token SET status = 'DONE', finished_at = ?, finished_by = ?, version = version + 1 WHERE id = ?")
            .params(Timestamp.from(clock.instant()), user.userId(), tokenId).update();
    }

    /** Version +1, live update after commit, and the EC-12 / turn-near messages. {@code fresh}: a token just issued. */
    private void afterChange(UUID tenantId, ScheduleDtos.Session s, UUID fresh) {
        TenantScope.apply(jdbc, tenantId);
        List<Row> waiting = rows(s.key(), "WAITING");
        for (int ahead = 0; ahead < waiting.size(); ahead++) {
            Row t = waiting.get(ahead);
            if (t.id().equals(fresh) || t.notifiedAhead() == null) {
                // new in line: told the token (if at all) when issued; "near" only once they have moved up to it
                jdbc.sql("UPDATE queue_token SET notified_ahead = ?, near_notified = ? WHERE id = ?")
                    .params(ahead, ahead <= props.turnNearAhead(), t.id()).update();
                continue;
            }
            if (ahead - t.notifiedAhead() >= 2) {                                     // EC-12: pushed back by 2 or more
                // EC-65: held back inside the 10-minute window; notified_ahead stays, so it is weighed again later
                if (tell(tenantId, t, "opd.queue_position", Map.of("token", String.valueOf(t.number()), "ahead", String.valueOf(ahead)),
                        "position:" + t.id() + ":" + ahead + ":" + t.version()))
                    jdbc.sql("UPDATE queue_token SET notified_ahead = ? WHERE id = ?").params(ahead, t.id()).update();
            } else if (ahead < t.notifiedAhead()) {
                jdbc.sql("UPDATE queue_token SET notified_ahead = ? WHERE id = ?").params(ahead, t.id()).update();
            }
            if (!t.nearNotified() && ahead <= props.turnNearAhead()) {
                // EC-65: inside the window it waits for the next queue change after the window (never lost)
                if (tell(tenantId, t, "opd.turn_near", Map.of("token", String.valueOf(t.number()), "ahead", String.valueOf(ahead),
                        "room", s.room() == null || s.room().isBlank() ? s.doctorName() : s.room()), "near:" + t.id() + ":" + t.version()))
                    jdbc.sql("UPDATE queue_token SET near_notified = true WHERE id = ?").param(t.id()).update();
            }
        }
        int v = bump(tenantId, s.key());
        events.changed(tenantId, s.key(), v);
    }

    private int bump(UUID tenantId, String key) {
        TenantScope.apply(jdbc, tenantId);
        return jdbc.sql("UPDATE queue_session SET version = version + 1, updated_at = now() WHERE session_key = ? RETURNING version")
            .param(key).query(Integer.class).single();
    }

    /** Sends a queue message; false when EC-65 holds it back (a queue message went to this phone in the last 10 minutes). */
    private boolean tell(UUID tenantId, Row t, String template, Map<String, String> params, String dedup) {
        var p = patients.contact(tenantId, t.patientId()).orElse(null);
        TenantScope.apply(jdbc, tenantId);
        if (p == null || p.phone() == null) return true;                     // nobody to tell: nothing to wait for
        if (notifications.throttledNow(tenantId, p.phone(), template)) { TenantScope.apply(jdbc, tenantId); return false; }
        send(tenantId, p, template, params, dedup);
        return true;
    }

    private void send(UUID tenantId, PatientRegistry.Contact p, String template, Map<String, String> extra, String dedup) {
        TenantScope.apply(jdbc, tenantId);
        String hospital = jdbc.sql("SELECT name FROM tenant WHERE id = ?").param(tenantId).query(String.class).optional().orElse("AmraCare");
        var params = new HashMap<>(extra);
        params.put("hospital", hospital);
        notifications.send(new NotificationRequest(tenantId, p.id(), p.phone(), Lang.of(p.language().name()), template, params, dedup));
        TenantScope.apply(jdbc, tenantId);
    }

    // ---------------------------------------------------------------- ordering

    static BigDecimal epoch(Instant i) {
        return BigDecimal.valueOf(i.getEpochSecond()).add(BigDecimal.valueOf(i.getNano() / 1000, 6)).setScale(6, RoundingMode.DOWN);
    }

    /** EC-12: in front of everyone waiting, after emergencies already at the front. */
    private BigDecimal emergencyKey(List<Row> waiting) {
        int run = 0;
        while (run < waiting.size() && waiting.get(run).kind() == Kind.EMERGENCY) run++;
        if (waiting.isEmpty()) return epoch(clock.instant());
        if (run == 0) return waiting.getFirst().sortKey().subtract(ONE);
        if (run == waiting.size()) return waiting.getLast().sortKey().add(ONE);
        return between(waiting, run - 1);
    }

    /** EC-13: after the next n waiting tokens. */
    private BigDecimal afterNext(List<Row> waiting, int n) {
        if (waiting.isEmpty()) return epoch(clock.instant());
        if (waiting.size() <= n) return waiting.getLast().sortKey().add(ONE);
        return between(waiting, n - 1);
    }

    /** A key between waiting[i] and waiting[i+1]; spreads the line out again when they are too close. */
    private BigDecimal between(List<Row> waiting, int i) {
        BigDecimal a = waiting.get(i).sortKey(), b = waiting.get(i + 1).sortKey();
        if (b.subtract(a).compareTo(MIN_GAP) < 0) {
            BigDecimal base = waiting.getFirst().sortKey();
            for (int k = 0; k < waiting.size(); k++)
                jdbc.sql("UPDATE queue_token SET sort_key = ? WHERE id = ?").params(base.add(BigDecimal.valueOf(k)), waiting.get(k).id()).update();
            a = base.add(BigDecimal.valueOf(i));
            b = a.add(ONE);
        }
        return a.add(b).divide(BigDecimal.TWO, 6, RoundingMode.DOWN);
    }

    private static int indexOf(List<Row> list, UUID id) {
        for (int i = 0; i < list.size(); i++) if (list.get(i).id().equals(id)) return i;
        return -1;
    }

    // ---------------------------------------------------------------- reading rows

    private static final String ROW_SELECT = """
        SELECT t.*, p.full_name AS patient_name, p.mrn AS patient_number, a.slot_start AS slot_start, m.number AS moved_number
          FROM queue_token t JOIN patient p ON p.id = t.patient_id
          LEFT JOIN appointment a ON a.id = t.appointment_id
          LEFT JOIN queue_token m ON m.id = t.moved_to_token""";

    private List<Row> rows(String key, String status) {
        return jdbc.sql(ROW_SELECT + " WHERE t.session_key = ? AND t.status = ? ORDER BY t.sort_key, t.number")
            .params(key, status).query((rs, n) -> row(rs)).list();
    }

    private Row called(String key) {
        return jdbc.sql(ROW_SELECT + " WHERE t.session_key = ? AND t.status = 'CALLED'").param(key)
            .query((rs, n) -> row(rs)).optional().orElse(null);
    }

    private Row tokenRow(UUID id) {
        return jdbc.sql(ROW_SELECT + " WHERE t.id = ?").param(id).query((rs, n) -> row(rs)).optional()
            .orElseThrow(() -> new UserError("token-not-found", "That token was not found."));
    }

    private Token token(UUID id) {
        Row r = tokenRow(id);
        Integer ahead = null;
        if (r.status() == TokenStatus.WAITING) ahead = indexOf(rows(sessionKeyOf(id), "WAITING"), id);
        return r.token(ahead);
    }

    private static Row row(ResultSet rs) throws SQLException {
        return new Row(rs.getObject("id", UUID.class), rs.getInt("number"), rs.getObject("patient_id", UUID.class),
            rs.getString("patient_name"), rs.getString("patient_number"), Kind.valueOf(rs.getString("kind")),
            TokenStatus.valueOf(rs.getString("status")), rs.getBigDecimal("sort_key"), rs.getBoolean("recalled"),
            (Integer) rs.getObject("notified_ahead"), rs.getBoolean("near_notified"), rs.getObject("appointment_id", UUID.class),
            rs.getObject("slot_start", LocalDateTime.class), instant(rs, "issued_at"), instant(rs, "called_at"),
            instant(rs, "finished_at"), rs.getString("note"), rs.getString("cancel_reason"), (Integer) rs.getObject("moved_number"),
            rs.getInt("version"));
    }

    private static Instant instant(ResultSet rs, String col) throws SQLException {
        Timestamp t = rs.getTimestamp(col);
        return t == null ? null : t.toInstant();
    }

    private QueueView view(UUID tenantId, ScheduleDtos.Session s, State st) {
        TenantScope.apply(jdbc, tenantId);
        List<Row> all = jdbc.sql(ROW_SELECT + " WHERE t.session_key = ? ORDER BY t.sort_key, t.number").param(s.key())
            .query((rs, n) -> row(rs)).list();
        Token now = null;
        List<Token> waiting = new ArrayList<>(), skipped = new ArrayList<>(), finished = new ArrayList<>();
        int done = 0;
        for (Row r : all) {
            switch (r.status()) {
                case CALLED -> now = r.token(null);
                case WAITING -> waiting.add(r.token(waiting.size()));
                case SKIPPED -> skipped.add(r.token(null));
                default -> { finished.add(r.token(null)); if (r.status() == TokenStatus.DONE) done++; }
            }
        }
        finished.sort(Comparator.comparing((Token t) -> t.finishedAt() == null ? t.issuedAt() : t.finishedAt()).reversed());
        if (finished.size() > 50) finished = finished.subList(0, 50);
        skipped.sort(Comparator.comparing(Token::number));
        String movedDoctor = null;
        if (st.movedTo() != null)
            movedDoctor = schedules.sessionByKey(tenantId, st.movedTo()).map(ScheduleDtos.Session::doctorName).orElse(null);
        TenantScope.apply(jdbc, tenantId);
        String closed = closedReason(s, st);
        return new QueueView(s, now, waiting, skipped, List.copyOf(finished), done, st.nextNumber(), closed == null, closed,
            st.lateMinutes(), st.movedTo(), movedDoctor, st.moveReason(), st.version());
    }

    private static Map<String, Object> auditMap(ScheduleDtos.Session s, Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("session", s.key());
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    private static String blankToNull(String s) { return s == null || s.isBlank() ? null : s.strip(); }
}
