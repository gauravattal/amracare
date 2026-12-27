package in.amracare.claims;

import in.amracare.audit.AuditLog;
import in.amracare.billing.Bills;
import in.amracare.claims.ClaimTrackerDtos.*;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.identity.StaffNames;
import in.amracare.shared.Ids;
import in.amracare.shared.IstClock;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * DEV-073 the claim tracker (handbook 9ax). Every step is an insert-only {@code claim_event}; {@link ClaimState} says
 * where a claim stands. CLAIM_MANAGE for everything except approving a write-off (CLAIM_WRITE_OFF, never by the person
 * who asked). The claim's rows are locked for each step, so two people cannot record the same step twice.
 */
@Service
public class ClaimTracker {
    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final Clock clock;
    private final Bills bills;

    private final org.springframework.context.ApplicationEventPublisher events;

    ClaimTracker(JdbcClient jdbc, AuditLog audit, Clock clock, Bills bills, org.springframework.context.ApplicationEventPublisher events) {
        this.jdbc = jdbc; this.audit = audit; this.clock = clock; this.bills = bills; this.events = events;
    }

    /**
     * DEV-075: what the payer has paid on a final bill's claim, TDS included (TDS counts as received). The tenant must
     * already be applied; joins the caller's transaction.
     */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public long paidByPayer(UUID billId) {
        return jdbc.sql("""
                SELECT coalesce((SELECT sum(e.amount_paise) FROM claim_event e JOIN claim c ON c.id = e.claim_id WHERE c.bill_id = ? AND e.kind = 'SETTLED'), 0)
                     + coalesce((SELECT sum(d.amount_paise) FROM claim_deduction d JOIN claim_event e ON e.id = d.event_id JOIN claim c ON c.id = e.claim_id
                                  WHERE c.bill_id = ? AND d.reason = 'TDS'), 0)""").params(billId, billId).query(Long.class).single();
    }

    // ---------------------------------------------------------------- lists

    @Transactional(readOnly = true)
    public List<ToFile> toFile(CurrentUser user, UUID branch) {
        Access.require(user, Permission.CLAIM_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return jdbc.sql("""
                SELECT b.id, b.number, b.admission_id, p.full_name, s.payer_name, s.amount_paise, b.finalised_at
                  FROM bill_payer_share s JOIN bill b ON b.id = s.bill_id JOIN patient p ON p.id = b.patient_id
                 WHERE b.facility_id = ? AND b.status = 'FINAL' AND s.amount_paise > 0 AND NOT EXISTS (SELECT 1 FROM claim c WHERE c.bill_id = b.id)
                 ORDER BY b.finalised_at, b.id""").param(branch)
            .query((rs, n) -> new ToFile(rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, UUID.class), rs.getString(4), rs.getString(5),
                rupees(rs.getLong(6)), rs.getTimestamp(7).toInstant())).list();
    }

    @Transactional(readOnly = true)
    public List<Summary> list(CurrentUser user, UUID branch, ClaimStatus only) {
        Access.require(user, Permission.CLAIM_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        var ids = jdbc.sql("SELECT id FROM claim WHERE facility_id = ? ORDER BY created_at DESC, id").param(branch).query(UUID.class).list();
        List<Summary> out = new ArrayList<>();
        for (UUID id : ids) {
            Head h = head(id);
            ClaimState st = state(h);
            if (only != null && st.status() != only) continue;
            out.add(new Summary(id, h.billNumber(), h.patientName(), h.payerName(), st.claimNumber(), st.status(), rupees(st.claimed()), rupees(st.paid()),
                rupees(Math.max(0, st.outstanding())), st.openQueryDue(), h.createdAt()));
        }
        return out;
    }

    /** EC-47: open queries, soonest deadline first, with the days left (negative when late). */
    @Transactional(readOnly = true)
    public List<QueryDue> queriesDue(CurrentUser user, UUID branch) {
        Access.require(user, Permission.CLAIM_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return openQueries(branch, new IstClock(clock).today());
    }

    List<QueryDue> openQueries(UUID branch, LocalDate today) {
        var rows = jdbc.sql("""
                SELECT q.claim_id, q.id, q.text, q.due_on FROM claim_event q JOIN claim c ON c.id = q.claim_id
                 WHERE q.kind = 'QUERY' AND (?::uuid IS NULL OR c.facility_id = ?::uuid)
                   AND NOT EXISTS (SELECT 1 FROM claim_event a WHERE a.answers = q.id)
                   AND NOT EXISTS (SELECT 1 FROM claim_event r WHERE r.claim_id = q.claim_id AND r.kind = 'REJECTED' AND r.seq > q.seq)
                 ORDER BY q.due_on, q.id""").params(branch, branch)
            .query((rs, n) -> new Object[]{rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getObject(4, LocalDate.class)}).list();
        List<QueryDue> out = new ArrayList<>();
        for (Object[] r : rows) {
            Head h = head((UUID) r[0]);
            LocalDate due = (LocalDate) r[3];
            out.add(new QueryDue(h.id(), (UUID) r[1], h.patientName(), h.payerName(), state(h).claimNumber(), (String) r[2], due,
                (int) ChronoUnit.DAYS.between(today, due)));
        }
        return out;
    }

    /** EC-49: rejections (the claim's latest decision) by payer and reason, most first. */
    @Transactional(readOnly = true)
    public List<RejectionRow> rejections(CurrentUser user, UUID branch, LocalDate from, LocalDate to) {
        Access.require(user, Permission.CLAIM_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return jdbc.sql("""
                SELECT y.name, e.reason_code, count(*), sum(c.claimed_paise)
                  FROM claim_event e JOIN claim c ON c.id = e.claim_id JOIN payer y ON y.id = c.payer_id
                 WHERE e.kind = 'REJECTED' AND c.facility_id = ? AND e.occurred_on BETWEEN ? AND ?
                 GROUP BY y.name, e.reason_code ORDER BY count(*) DESC, y.name, e.reason_code""").params(branch, from, to)
            .query((rs, n) -> new RejectionRow(rs.getString(1), RejectionReason.valueOf(rs.getString(2)), rs.getInt(3), rupees(rs.getLong(4)))).list();
    }

    // ---------------------------------------------------------------- one claim

    @Transactional(readOnly = true)
    public Claim get(CurrentUser user, UUID branch, UUID id) {
        Access.require(user, Permission.CLAIM_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return view(at(id, branch, false));
    }

    @Transactional
    public Claim create(CurrentUser user, UUID branch, NewClaim in) {
        Access.require(user, Permission.CLAIM_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        record B(UUID admission, UUID patient, UUID payer, long share, String status) {}
        var b = jdbc.sql("""
                SELECT b.admission_id, b.patient_id, s.payer_id, s.amount_paise, b.status FROM bill b JOIN bill_payer_share s ON s.bill_id = b.id
                 WHERE b.id = ? AND b.facility_id = ? FOR UPDATE OF b""").params(in.billId(), branch)
            .query((rs, n) -> new B(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class), rs.getLong(4), rs.getString(5)))
            .optional().orElseThrow(() -> new UserError("no-payer-share", "That bill has no payer's share at this branch."));
        if (!b.status().equals("FINAL")) throw new UserError("bill-not-final", "Only a final bill can be claimed.");
        if (b.share() <= 0) throw new UserError("no-payer-share", "The payer pays nothing on that bill.");
        UUID preauth = jdbc.sql("SELECT id FROM preauth WHERE admission_id = ?").param(b.admission()).query(UUID.class).optional().orElse(null);
        UUID id = Ids.newId();
        try {
            jdbc.sql("""
                    INSERT INTO claim (id, tenant_id, facility_id, bill_id, admission_id, patient_id, payer_id, preauth_id, claimed_paise, created_at, created_by, created_name)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(id, user.tenantId(), branch, in.billId(), b.admission(), b.patient(), b.payer(), preauth, b.share(), now(), user.userId(),
                    StaffNames.of(user)).update();
        } catch (DuplicateKeyException e) {
            throw new UserError("claim-exists", "That bill already has a claim.");
        }
        jdbc.sql("INSERT INTO claim_tenant (tenant_id) VALUES (?) ON CONFLICT DO NOTHING").param(user.tenantId()).update();
        audit.record("claims.claim_made", "claim", id, branch, Map.of("bill", in.billId().toString(), "claimed", rupees(b.share())));
        return view(head(id));
    }

    @Transactional
    public Claim submit(CurrentUser user, UUID branch, UUID id, Submit in) {
        var c = step(user, branch, id);
        if (c.state.status() != ClaimStatus.TO_SUBMIT) throw new UserError("claim-submitted", "This claim was already sent.");
        notFuture(in.submittedOn());
        event(user, c, EventKind.SUBMITTED, null, in.claimNumber().strip(), null, null, blank(in.note()), null, in.submittedOn(), null);
        return done(user, branch, c, "claims.claim_submitted", Map.of("claim_number", in.claimNumber().strip()));
    }

    /** EC-47: the payer asks something by a date; the claim waits on it. */
    @Transactional
    public Claim query(CurrentUser user, UUID branch, UUID id, Query in) {
        var c = step(user, branch, id);
        need(c, ClaimStatus.SUBMITTED, ClaimStatus.PARTLY_SETTLED);
        notFuture(in.receivedOn());
        if (in.dueOn().isBefore(in.receivedOn())) throw new UserError("bad-due", "The deadline is before the query came.");
        event(user, c, EventKind.QUERY, null, null, in.dueOn(), null, in.question().strip(), null, in.receivedOn(), null);
        return done(user, branch, c, "claims.query_recorded", Map.of("due", in.dueOn().toString()));
    }

    @Transactional
    public Claim answer(CurrentUser user, UUID branch, UUID id, UUID queryId, Answer in) {
        var c = step(user, branch, id);
        if (!queryId.equals(c.state.openQuery())) throw new UserError("query-not-open", "That query is not open on this claim.");
        notFuture(in.sentOn());
        event(user, c, EventKind.QUERY_ANSWERED, null, null, null, null, in.answer().strip(), null, in.sentOn(), queryId);
        return done(user, branch, c, "claims.query_answered", Map.of());
    }

    /** A larger total, before any settlement; at most the bill's payable. */
    @Transactional
    public Claim enhance(CurrentUser user, UUID branch, UUID id, Enhance in) {
        var c = step(user, branch, id);
        need(c, ClaimStatus.SUBMITTED, ClaimStatus.QUERY);
        notFuture(in.sentOn());
        long total = paise(in.newTotal());
        if (total <= c.state.claimed()) throw new UserError("enhance-not-more", "An enhancement asks for more than ₹" + rupees(c.state.claimed()) + ".");
        long payable = jdbc.sql("SELECT payable_paise FROM bill WHERE id = ?").param(c.head.billId()).query(Long.class).single();
        if (total > payable) throw new UserError("enhance-too-much", "A claim cannot be more than the bill (₹" + rupees(payable) + ").");
        event(user, c, EventKind.ENHANCED, total, null, null, null, blank(in.note()), null, in.sentOn(), null);
        return done(user, branch, c, "claims.claim_enhanced", Map.of("claimed", rupees(total)));
    }

    /** EC-48: money from the payer and what it held back, line by line. */
    @Transactional
    public Claim settle(CurrentUser user, UUID branch, UUID id, Settle in) {
        var c = step(user, branch, id);
        need(c, ClaimStatus.SUBMITTED, ClaimStatus.PARTLY_SETTLED);
        notFuture(in.paidOn());
        long paid = paise(in.paid()), held = 0;
        for (DeductionLine d : in.deductions()) held += paise(d.amount());
        if (paid + held <= 0) throw new UserError("settle-nothing", "Enter what the payer paid or held back.");
        if (paid + held > c.state.outstanding())
            throw new UserError("settle-too-much", "That is more than the ₹" + rupees(c.state.outstanding()) + " outstanding.");
        UUID e = event(user, c, EventKind.SETTLED, paid, null, null, null, blank(in.note()), blank(in.utr()), in.paidOn(), null);
        for (DeductionLine d : in.deductions())
            jdbc.sql("INSERT INTO claim_deduction (id, tenant_id, event_id, reason, amount_paise, note) VALUES (?, ?, ?, ?, ?, ?)")
                .params(Ids.newId(), user.tenantId(), e, d.reason().name(), paise(d.amount()), blank(d.note())).update();
        events.publishEvent(new in.amracare.billing.BillMoneyChanged(user.tenantId(), branch, c.head.billId()));   // DEV-075 payouts
        return done(user, branch, c, "claims.claim_settled", Map.of("paid", rupees(paid), "held_back", rupees(held)));
    }

    /** EC-49: rejected, with the payer's reason. */
    @Transactional
    public Claim reject(CurrentUser user, UUID branch, UUID id, Reject in) {
        var c = step(user, branch, id);
        need(c, ClaimStatus.SUBMITTED, ClaimStatus.QUERY);
        if (c.state.settledAny()) throw new UserError("claim-settled", "The payer has paid on this claim; record a settlement instead.");
        notFuture(in.rejectedOn());
        event(user, c, EventKind.REJECTED, null, null, null, in.reason(), in.text().strip(), blank(in.reference()), in.rejectedOn(), null);
        return done(user, branch, c, "claims.claim_rejected", Map.of("reason", in.reason().name()));
    }

    @Transactional
    public Claim appeal(CurrentUser user, UUID branch, UUID id, Appeal in) {
        var c = step(user, branch, id);
        need(c, ClaimStatus.REJECTED);
        notFuture(in.sentOn());
        event(user, c, EventKind.APPEALED, null, null, null, null, in.note().strip(), null, in.sentOn(), null);
        return done(user, branch, c, "claims.claim_appealed", Map.of());
    }

    /** EC-48/49: what the payer will not pay, moved to the patient (they owe it on the same final bill). */
    @Transactional
    public Claim toPatient(CurrentUser user, UUID branch, UUID id, Shortfall in) {
        var c = step(user, branch, id);
        long amount = shortfall(c, in);
        UUID e = event(user, c, EventKind.TO_PATIENT, amount, null, null, null, in.note().strip(), null, new IstClock(clock).today(), null);
        bills.moveToPatient(user.tenantId(), c.head.billId(), e, amount, user.userId());
        return done(user, branch, c, "claims.moved_to_patient", Map.of("amount", rupees(amount)));
    }

    /** EC-48: ask to write off what the payer will not pay; another person approves. */
    @Transactional
    public Claim askWriteOff(CurrentUser user, UUID branch, UUID id, Shortfall in) {
        var c = step(user, branch, id);
        long amount = shortfall(c, in);
        event(user, c, EventKind.WRITE_OFF_ASKED, amount, null, null, null, in.note().strip(), null, new IstClock(clock).today(), null);
        return done(user, branch, c, "claims.write_off_asked", Map.of("amount", rupees(amount)));
    }

    @Transactional
    public Claim decideWriteOff(CurrentUser user, UUID branch, UUID id, UUID askId, WriteOffDecision in) {
        Access.require(user, Permission.CLAIM_WRITE_OFF, branch);
        TenantScope.apply(jdbc, user.tenantId());
        var c = new Locked(at(id, branch, true));
        if (!askId.equals(c.state.writeOffAsk())) throw new UserError("write-off-not-waiting", "That write-off is not waiting for a decision.");
        String asker = jdbc.sql("SELECT recorded_by FROM claim_event WHERE id = ?").param(askId).query(String.class).single();
        if (asker.equals(user.userId())) throw new UserError("same-person", "Someone else must approve a write-off you asked for.");
        if (!in.approve() && (in.note() == null || in.note().isBlank())) throw new UserError("note-needed", "Say why the write-off is refused.");
        event(user, c, in.approve() ? EventKind.WRITE_OFF_APPROVED : EventKind.WRITE_OFF_REFUSED, null, null, null, null, blank(in.note()), null,
            new IstClock(clock).today(), askId);
        return done(user, branch, c, in.approve() ? "claims.write_off_approved" : "claims.write_off_refused", Map.of("amount", rupees(c.state.writeOffWaiting())));
    }

    // ---------------------------------------------------------------- papers

    @Transactional
    public Claim upload(CurrentUser user, UUID branch, UUID id, String uploadId, String name, byte[] file, String fileName) {
        var c = step(user, branch, id);
        if (uploadId == null || uploadId.length() < 8 || uploadId.length() > 64) throw new UserError("bad-upload-id", "The upload has no id.");
        if (file.length == 0 || file.length > 10 * 1024 * 1024) throw new UserError("file-size", "The file must be at most 10 MB.");
        String type = contentType(file);
        if (type == null) throw new UserError("file-type", "Only PDF, JPEG or PNG files.");
        String label = name == null ? "" : name.strip().replaceAll("\\s+", " ");
        if (label.length() < 2 || label.length() > 120) throw new UserError("bad-name", "Say what the paper is.");
        String clean = fileName == null ? "paper" : fileName.replaceAll("[^A-Za-z0-9._ -]", "_");
        if (clean.length() > 100) clean = clean.substring(0, 100);
        int n = jdbc.sql("""
                INSERT INTO claim_document (id, tenant_id, claim_id, upload_id, name, content_type, file, file_name, sha256, uploaded_at, uploaded_by, uploaded_name)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT (claim_id, upload_id) DO NOTHING""")
            .params(Ids.newId(), user.tenantId(), id, uploadId, label, type, file, clean, sha256(file), now(), user.userId(), StaffNames.of(user)).update();
        if (n > 0) audit.record("claims.paper_uploaded", "claim", id, branch, Map.of("name", label));
        return view(c.head);
    }

    public record File(String contentType, String fileName, byte[] bytes) {}

    @Transactional
    public File download(CurrentUser user, UUID branch, UUID id, UUID documentId) {
        Access.require(user, Permission.CLAIM_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        at(id, branch, false);
        File f = jdbc.sql("SELECT content_type, file_name, file FROM claim_document WHERE id = ? AND claim_id = ?").params(documentId, id)
            .query((rs, n) -> new File(rs.getString(1), rs.getString(2), rs.getBytes(3))).optional()
            .orElseThrow(() -> new UserError("document-not-found", "That paper is not on this claim."));
        audit.record("claims.paper_opened", "claim", id, branch, Map.of("document", documentId.toString()));
        return f;
    }

    // ---------------------------------------------------------------- settings (EC-47 reminders)

    @Transactional(readOnly = true)
    public Setting setting(CurrentUser user, UUID branch) {
        Access.require(user, Permission.CLAIM_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return readSetting();
    }

    @Transactional
    public Setting saveSetting(CurrentUser user, UUID branch, SaveSetting in) {
        Access.require(user, Permission.CLAIM_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        String phone = in.reminderPhone() == null || in.reminderPhone().isBlank() ? null : in.reminderPhone().replaceAll("[\\s-]", "");
        if (phone != null && !phone.matches("\\+?\\d{10,13}")) throw new UserError("bad-phone", "Enter a 10-digit mobile number.");
        String name = blank(in.reminderName());
        if (phone != null && (name == null || name.length() < 2)) throw new UserError("name-needed", "Enter whose mobile it is.");
        jdbc.sql("INSERT INTO claims_setting (tenant_id) VALUES (?) ON CONFLICT DO NOTHING").param(user.tenantId()).update();
        int n = jdbc.sql("""
                UPDATE claims_setting SET reminder_name = ?, reminder_phone = ?, reminder_lang = ?, remind_days = ?, version = version + 1, updated_at = ?, updated_by = ?
                 WHERE tenant_id = ? AND version = ?""")
            .params(phone == null ? null : name, phone, in.reminderLang(), in.remindDays(), now(), user.userId(), user.tenantId(), in.version()).update();
        if (n == 0) throw new UserError("setting-changed", "Someone changed these settings. Reload and try again.");
        jdbc.sql("INSERT INTO claim_tenant (tenant_id) VALUES (?) ON CONFLICT DO NOTHING").param(user.tenantId()).update();
        audit.record("claims.reminder_setting", "tenant", user.tenantId(), branch, Map.of("days", in.remindDays(), "phone_set", phone != null));
        return readSetting();
    }

    Setting readSetting() {
        return jdbc.sql("SELECT reminder_name, reminder_phone, reminder_lang, remind_days, version FROM claims_setting").query((rs, n) ->
                new Setting(rs.getString(1), rs.getString(2), rs.getString(3), rs.getInt(4), rs.getInt(5))).optional()
            .orElse(new Setting(null, null, "en", 2, 0));
    }

    // ---------------------------------------------------------------- helpers

    record Head(UUID id, UUID facility, UUID billId, String billNumber, UUID admissionId, String admissionNumber, UUID patientId, String patientName,
                UUID payerId, String payerName, long initial, java.time.Instant createdAt, String createdBy) {}

    private final class Locked {
        final Head head; final ClaimState state; final List<ClaimState.E> events;
        Locked(Head h) { head = h; events = events(h.id()); state = ClaimState.of(h.initial(), events); }
    }

    private Locked step(CurrentUser user, UUID branch, UUID id) {
        Access.require(user, Permission.CLAIM_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return new Locked(at(id, branch, true));
    }

    private Head at(UUID id, UUID branch, boolean lock) {
        // claim is insert-only (no UPDATE grant, so no FOR UPDATE): a transaction lock on the claim's id keeps steps in order
        if (lock) jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(?, 73))").param(id.toString()).query((rs, n) -> 1).single();
        Head h = head(id);
        if (h == null || !h.facility().equals(branch)) throw new UserError("claim-not-found", "That claim was not found at this branch.");
        return h;
    }

    private Head head(UUID id) {
        return jdbc.sql("""
                SELECT c.id, c.facility_id, c.bill_id, b.number, c.admission_id, a.number, c.patient_id, p.full_name, c.payer_id, y.name, c.claimed_paise,
                       c.created_at, c.created_name
                  FROM claim c JOIN bill b ON b.id = c.bill_id JOIN admission a ON a.id = c.admission_id JOIN patient p ON p.id = c.patient_id
                  JOIN payer y ON y.id = c.payer_id WHERE c.id = ?""").param(id)
            .query((rs, n) -> new Head(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class), rs.getString(4),
                rs.getObject(5, UUID.class), rs.getString(6), rs.getObject(7, UUID.class), rs.getString(8), rs.getObject(9, UUID.class), rs.getString(10),
                rs.getLong(11), rs.getTimestamp(12).toInstant(), rs.getString(13))).optional().orElse(null);
    }

    private ClaimState state(Head h) { return ClaimState.of(h.initial(), events(h.id())); }

    private List<ClaimState.E> events(UUID claim) {
        Map<UUID, List<ClaimState.D>> ded = new HashMap<>();
        jdbc.sql("SELECT d.event_id, d.reason, d.amount_paise FROM claim_deduction d JOIN claim_event e ON e.id = d.event_id WHERE e.claim_id = ?").param(claim)
            .query(rs -> { ded.computeIfAbsent(rs.getObject(1, UUID.class), k -> new ArrayList<>())
                .add(new ClaimState.D(DeductionReason.valueOf(rs.getString(2)), rs.getLong(3))); });
        return jdbc.sql("SELECT id, kind, amount_paise, claim_number, due_on, answers FROM claim_event WHERE claim_id = ? ORDER BY seq").param(claim)
            .query((rs, n) -> {
                UUID id = rs.getObject(1, UUID.class);
                long a = rs.getLong(3);
                return new ClaimState.E(id, EventKind.valueOf(rs.getString(2)), rs.wasNull() ? null : a, rs.getString(4), rs.getObject(5, LocalDate.class),
                    rs.getObject(6, UUID.class), ded.getOrDefault(id, List.of()));
            }).list();
    }

    private UUID event(CurrentUser user, Locked c, EventKind kind, Long amount, String claimNumber, LocalDate due, RejectionReason reason, String text,
                       String reference, LocalDate on, UUID answers) {
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO claim_event (id, tenant_id, claim_id, seq, kind, amount_paise, claim_number, due_on, reason_code, text, reference, occurred_on, answers,
                                         recorded_at, recorded_by, recorded_name)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
            .params(id, user.tenantId(), c.head.id(), c.events.size() + 1, kind.name(), amount, claimNumber, due, reason == null ? null : reason.name(), text,
                reference, on, answers, now(), user.userId(), StaffNames.of(user)).update();
        return id;
    }

    private Claim done(CurrentUser user, UUID branch, Locked c, String action, Map<String, Object> details) {
        audit.record(action, "claim", c.head.id(), branch, details);
        return view(c.head);
    }

    private static void need(Locked c, ClaimStatus... ok) {
        if (Arrays.asList(ok).contains(c.state.status())) return;
        throw new UserError(switch (c.state.status()) {
            case TO_SUBMIT -> "claim-not-submitted";
            case QUERY -> "query-open";
            case REJECTED -> "claim-rejected";
            case CLOSED -> "claim-closed";
            default -> "claim-wrong-step";
        }, "That step does not fit where the claim stands (" + c.state.status().name().toLowerCase(Locale.ROOT).replace('_', ' ') + ").");
    }

    private long shortfall(Locked c, Shortfall in) {
        need(c, ClaimStatus.PARTLY_SETTLED, ClaimStatus.REJECTED);
        if (c.state.writeOffAsk() != null) throw new UserError("write-off-waiting", "A write-off waits for approval; decide it first.");
        long amount = paise(in.amount());
        if (amount <= 0 || amount > c.state.outstanding())
            throw new UserError("shortfall-too-much", "Enter at most the ₹" + rupees(c.state.outstanding()) + " outstanding.");
        return amount;
    }

    private void notFuture(LocalDate d) {
        if (d.isAfter(new IstClock(clock).today())) throw new UserError("date-in-future", "That date is in the future.");
    }

    private Claim view(Head h) {
        var events = events(h.id());
        ClaimState st = ClaimState.of(h.initial(), events);
        Map<UUID, List<Deduction>> ded = new HashMap<>();
        jdbc.sql("SELECT d.event_id, d.reason, d.amount_paise, d.note FROM claim_deduction d JOIN claim_event e ON e.id = d.event_id WHERE e.claim_id = ? ORDER BY d.id")
            .param(h.id()).query(rs -> { ded.computeIfAbsent(rs.getObject(1, UUID.class), k -> new ArrayList<>())
                .add(new Deduction(DeductionReason.valueOf(rs.getString(2)), rupees(rs.getLong(3)), rs.getString(4))); });
        var answered = new HashSet<UUID>();
        for (var e : events) if (e.answers() != null) answered.add(e.answers());
        var list = jdbc.sql("SELECT * FROM claim_event WHERE claim_id = ? ORDER BY seq").param(h.id()).query((rs, n) -> {
            UUID id = rs.getObject("id", UUID.class);
            long a = rs.getLong("amount_paise"); boolean noA = rs.wasNull();
            String reason = rs.getString("reason_code");
            EventKind kind = EventKind.valueOf(rs.getString("kind"));
            boolean closed = (kind == EventKind.QUERY || kind == EventKind.WRITE_OFF_ASKED) && answered.contains(id);
            return new Event(id, rs.getInt("seq"), kind, noA ? null : rupees(a), rs.getString("claim_number"),
                rs.getObject("due_on", LocalDate.class), reason == null ? null : RejectionReason.valueOf(reason), rs.getString("text"), rs.getString("reference"),
                rs.getObject("occurred_on", LocalDate.class), rs.getObject("answers", UUID.class), ded.getOrDefault(id, List.of()),
                rs.getTimestamp("recorded_at").toInstant(), rs.getString("recorded_name"), closed || (kind == EventKind.QUERY && !id.equals(st.openQuery())));
        }).list();
        var docs = jdbc.sql("SELECT id, name, content_type, file_name, octet_length(file), uploaded_at, uploaded_name FROM claim_document WHERE claim_id = ? ORDER BY uploaded_at, id")
            .param(h.id()).query((rs, n) -> new Document(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4), rs.getLong(5),
                rs.getTimestamp(6).toInstant(), rs.getString(7))).list();
        return new Claim(h.id(), h.billId(), h.billNumber(), h.admissionId(), h.admissionNumber(), h.patientId(), h.patientName(), h.payerId(), h.payerName(),
            st.claimNumber(), st.status(), rupees(st.claimed()), rupees(st.paid()), rupees(st.tds()), rupees(st.deducted()), rupees(st.toPatient()),
            rupees(st.writtenOff()), rupees(Math.max(0, st.outstanding())), st.writeOffAsk() != null, list, docs, h.createdAt(), h.createdBy());
    }

    static long paise(String rupees) { return new BigDecimal(rupees).movePointRight(2).longValueExact(); }

    static String rupees(long paise) { return BigDecimal.valueOf(paise, 2).toPlainString(); }

    private static String blank(String s) { return s == null || s.isBlank() ? null : s.strip(); }

    private Timestamp now() { return Timestamp.from(clock.instant()); }

    private static String contentType(byte[] f) {
        if (f.length >= 5 && f[0] == '%' && f[1] == 'P' && f[2] == 'D' && f[3] == 'F' && f[4] == '-') return "application/pdf";
        if (f.length >= 3 && (f[0] & 0xff) == 0xFF && (f[1] & 0xff) == 0xD8 && (f[2] & 0xff) == 0xFF) return "image/jpeg";
        if (f.length >= 8 && (f[0] & 0xff) == 0x89 && f[1] == 'P' && f[2] == 'N' && f[3] == 'G') return "image/png";
        return null;
    }

    private static String sha256(byte[] f) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(f)); }
        catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
