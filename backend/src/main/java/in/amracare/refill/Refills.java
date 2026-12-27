package in.amracare.refill;

import in.amracare.audit.AuditLog;
import in.amracare.identity.*;
import in.amracare.notification.NotificationRequest;
import in.amracare.notification.Notifications;
import in.amracare.patient.PatientRecords;
import in.amracare.refill.RefillDtos.*;
import in.amracare.shared.Ids;
import in.amracare.shared.Lang;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * DEV-091 (handbook 9bh): REQUESTED (patient app) → APPROVED or DECLINED (a doctor, PRESCRIPTION_WRITE) → READY
 * (pharmacy, DISPENSE) → COLLECTED; the patient may cancel while it waits for a doctor. Only the prescription in
 * force, signed within 180 days, one open refill at a time. Each step is an event; the number that asked gets a
 * message when a doctor decides and when it is ready.
 */
@Service
public class Refills {
    static final Duration MAX_AGE = Duration.ofDays(180);
    private static final Set<State> OPEN = EnumSet.of(State.REQUESTED, State.APPROVED, State.READY);
    private final JdbcClient jdbc;
    private final PatientRecords records;
    private final AuditLog audit;
    private final Clock clock;
    private final Notifications notifications;
    private final TransactionTemplate tx;

    Refills(JdbcClient jdbc, PatientRecords records, AuditLog audit, Clock clock, Notifications notifications, PlatformTransactionManager txm) {
        this.jdbc = jdbc; this.records = records; this.audit = audit; this.clock = clock; this.notifications = notifications; this.tx = new TransactionTemplate(txm);
    }

    // ---------------------------------------------------------------- the patient app

    private UUID tenantFor(PatientUser u, UUID patient) {
        return records.tenantOf(u.phone(), patient).orElseThrow(() -> new UserError("patient-not-found", "This record is not open to your mobile number.")).tenantId();
    }

    public Refill ask(PatientUser u, UUID patient, UUID rx, NewRefill in) {
        UUID tenant = tenantFor(u, patient);
        return tx.execute(s -> {
            TenantScope.apply(jdbc, tenant);
            lock("refill-rx:" + rx);
            record Rx(UUID facility, int version, Instant signedAt) {}
            var r = jdbc.sql("""
                    SELECT p.facility_id, v.version, v.written_at FROM prescription p JOIN prescription_version v ON v.prescription_id = p.id
                     WHERE p.id = ? AND p.patient_id = ? AND v.status = 'SIGNED' ORDER BY v.version DESC LIMIT 1""").params(rx, patient)
                .query((rs, n) -> new Rx(rs.getObject(1, UUID.class), rs.getInt(2), rs.getTimestamp(3).toInstant())).optional()
                .orElseThrow(() -> new UserError("rx-not-found", "That prescription is not on this record."));
            if (r.signedAt().plus(MAX_AGE).isBefore(clock.instant()))
                throw new UserError("rx-too-old", "This prescription is more than six months old. Please book a visit with the doctor.");
            for (UUID open : jdbc.sql("SELECT id FROM refill_request WHERE prescription_id = ?").param(rx).query(UUID.class).list())
                if (OPEN.contains(state(open))) throw new UserError("refill-open", "A refill of this prescription is already on its way.");
            UUID id = Ids.newId();
            jdbc.sql("""
                    INSERT INTO refill_request (id, tenant_id, facility_id, patient_id, prescription_id, version, note, phone, requested_at, requested_by)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(id, tenant, r.facility(), patient, rx, r.version(), blank(in == null ? null : in.note()), u.phone(), Timestamp.from(clock.instant()),
                    "patient:" + u.userId()).update();
            audit.recordSystem(tenant, "patient-app", "refill.requested", "refill_request", id, Map.of("prescription", rx.toString(), "version", r.version()));
            return view(id);
        });
    }

    public List<Refill> mine(PatientUser u, UUID patient) {
        UUID tenant = tenantFor(u, patient);
        return tx.execute(s -> {
            TenantScope.apply(jdbc, tenant);
            return jdbc.sql("SELECT id FROM refill_request WHERE patient_id = ? ORDER BY requested_at DESC LIMIT 50").param(patient).query(UUID.class).list()
                .stream().map(this::view).toList();
        });
    }

    public Refill cancel(PatientUser u, UUID patient, UUID id) {
        UUID tenant = tenantFor(u, patient);
        return tx.execute(s -> {
            TenantScope.apply(jdbc, tenant);
            if (jdbc.sql("SELECT count(*) FROM refill_request WHERE id = ? AND patient_id = ?").params(id, patient).query(Long.class).single() == 0)
                throw new UserError("refill-not-found", "That refill is not on this record.");
            step(tenant, id, State.REQUESTED, State.CANCELLED, null, "patient:" + u.userId(), u.name() == null ? "Patient" : u.name());
            return view(id);
        });
    }

    // ---------------------------------------------------------------- staff

    /** Doctors see refills waiting for a decision; the pharmacy sees approved and ready ones. */
    @Transactional(readOnly = true)
    public List<Refill> list(CurrentUser user, UUID branch, State state) {
        if (state == State.REQUESTED) Access.require(user, Permission.PRESCRIPTION_WRITE, branch);
        else if (!Access.can(user, Permission.DISPENSE, branch)) Access.require(user, Permission.PRESCRIPTION_WRITE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return jdbc.sql("SELECT id FROM refill_request WHERE facility_id = ? AND requested_at > ? ORDER BY requested_at LIMIT 500")
            .params(branch, Timestamp.from(clock.instant().minus(Duration.ofDays(60)))).query(UUID.class).list()
            .stream().map(this::view).filter(r -> r.state() == state).toList();
    }

    @Transactional
    public Refill approve(CurrentUser user, UUID branch, UUID id, Decision in) {
        Access.require(user, Permission.PRESCRIPTION_WRITE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        var r = atBranch(id, branch);
        int inForce = jdbc.sql("SELECT max(version) FROM prescription_version WHERE prescription_id = ? AND status = 'SIGNED'").param(r.prescriptionId()).query(Integer.class).single();
        if (inForce != r.version()) throw new UserError("rx-changed", "The prescription was changed after this refill was asked for. Decline it and ask the patient to request again.");
        step(user.tenantId(), id, State.REQUESTED, State.APPROVED, blank(in == null ? null : in.note()), user.userId(), StaffNames.of(user));
        audit.record("refill.approved", "refill_request", id, branch, Map.of());
        tell(user.tenantId(), id, "refill.approved", Map.of("doctor", StaffNames.of(user)));
        return view(id);
    }

    @Transactional
    public Refill decline(CurrentUser user, UUID branch, UUID id, Decline in) {
        Access.require(user, Permission.PRESCRIPTION_WRITE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        atBranch(id, branch);
        step(user.tenantId(), id, State.REQUESTED, State.DECLINED, in.reason().strip(), user.userId(), StaffNames.of(user));
        audit.record("refill.declined", "refill_request", id, branch, Map.of("reason", in.reason().strip()));
        tell(user.tenantId(), id, "refill.declined", Map.of("doctor", StaffNames.of(user), "reason", in.reason().strip()));
        return view(id);
    }

    @Transactional
    public Refill ready(CurrentUser user, UUID branch, UUID id) {
        Access.require(user, Permission.DISPENSE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        atBranch(id, branch);
        step(user.tenantId(), id, State.APPROVED, State.READY, null, user.userId(), StaffNames.of(user));
        audit.record("refill.ready", "refill_request", id, branch, Map.of());
        String b = jdbc.sql("SELECT name FROM facility WHERE id = ?").param(branch).query(String.class).single();
        tell(user.tenantId(), id, "refill.ready", Map.of("branch", b));
        return view(id);
    }

    @Transactional
    public Refill collected(CurrentUser user, UUID branch, UUID id) {
        Access.require(user, Permission.DISPENSE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        atBranch(id, branch);
        step(user.tenantId(), id, State.READY, State.COLLECTED, null, user.userId(), StaffNames.of(user));
        audit.record("refill.collected", "refill_request", id, branch, Map.of());
        return view(id);
    }

    // ---------------------------------------------------------------- helpers (tenant applied)

    private Refill atBranch(UUID id, UUID branch) {
        var r = jdbc.sql("SELECT facility_id FROM refill_request WHERE id = ?").param(id).query(UUID.class).optional();
        if (r.isEmpty() || !r.get().equals(branch)) throw new UserError("refill-not-found", "That refill is not at this branch.");
        return view(id);
    }

    /** One step from {@code from} to {@code to}, under the refill's lock. */
    private void step(UUID tenant, UUID id, State from, State to, String text, String by, String byName) {
        lock("refill:" + id);
        State now = state(id);
        if (now != from) throw new UserError("refill-state", switch (now) {
            case DECLINED -> "A doctor declined this refill.";
            case CANCELLED -> "This refill was cancelled.";
            case COLLECTED -> "This refill was collected.";
            case READY -> "This refill is already ready.";
            case APPROVED -> "A doctor has already approved this refill.";
            case REQUESTED -> "A doctor has not approved this refill yet.";
        });
        int seq = jdbc.sql("SELECT coalesce(max(seq), 0) + 1 FROM refill_event WHERE refill_id = ?").param(id).query(Integer.class).single();
        jdbc.sql("INSERT INTO refill_event (id, tenant_id, refill_id, seq, kind, text, at, by_id, by_name) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)")
            .params(Ids.newId(), tenant, id, seq, to.name(), text, Timestamp.from(clock.instant()), by, byName).update();
    }

    private State state(UUID id) {
        return jdbc.sql("SELECT kind FROM refill_event WHERE refill_id = ? ORDER BY seq DESC LIMIT 1").param(id).query(String.class).optional()
            .map(State::valueOf).orElse(State.REQUESTED);
    }

    private void tell(UUID tenant, UUID id, String template, Map<String, String> extra) {
        record T(UUID patient, String phone, String lang, String hospital) {}
        var t = jdbc.sql("""
                SELECT r.patient_id, r.phone, p.preferred_language, tn.name FROM refill_request r JOIN patient p ON p.id = r.patient_id JOIN tenant tn ON tn.id = r.tenant_id
                 WHERE r.id = ?""").param(id).query((rs, n) -> new T(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4))).single();
        var params = new HashMap<String, String>(extra);
        params.put("hospital", t.hospital());
        notifications.send(new NotificationRequest(tenant, t.patient(), t.phone(), t.lang() == null ? Lang.EN : Lang.of(t.lang()), template, params, template + ":" + id));
    }

    Refill view(UUID id) {
        record R(UUID rx, int version, String note, Instant at, String patient, String number, String hospital, String branch) {}
        var r = jdbc.sql("""
                SELECT r.prescription_id, r.version, r.note, r.requested_at, p.full_name, p.mrn, t.name, f.name
                  FROM refill_request r JOIN patient p ON p.id = r.patient_id JOIN tenant t ON t.id = r.tenant_id JOIN facility f ON f.id = r.facility_id WHERE r.id = ?""")
            .param(id).query((rs, n) -> new R(rs.getObject(1, UUID.class), rs.getInt(2), rs.getString(3), rs.getTimestamp(4).toInstant(), rs.getString(5), rs.getString(6),
                rs.getString(7), rs.getString(8))).single();
        record V(UUID id, String doctor, Instant at) {}
        var v = jdbc.sql("SELECT id, written_by_name, written_at FROM prescription_version WHERE prescription_id = ? AND version = ?").params(r.rx(), r.version())
            .query((rs, n) -> new V(rs.getObject(1, UUID.class), rs.getString(2), rs.getTimestamp(3).toInstant())).single();
        var meds = jdbc.sql("SELECT drug_name FROM prescription_item WHERE version_id = ? ORDER BY line").param(v.id()).query(String.class).list();
        List<Step> steps = new ArrayList<>();
        steps.add(new Step(State.REQUESTED, r.at(), "", r.note()));
        steps.addAll(jdbc.sql("SELECT kind, at, by_name, text FROM refill_event WHERE refill_id = ? ORDER BY seq").param(id)
            .query((rs, n) -> new Step(State.valueOf(rs.getString(1)), rs.getTimestamp(2).toInstant(), rs.getString(3), rs.getString(4))).list());
        return new Refill(id, r.rx(), r.version(), r.patient(), r.number(), r.hospital(), r.branch(), v.doctor(), v.at(), meds, steps.getLast().state(), r.note(),
            r.at(), steps);
    }

    private void lock(String key) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(?, 91))").param(key).query((rs, n) -> 1).list();
    }

    private static String blank(String s) { return s == null || s.isBlank() ? null : s.strip(); }
}
