package in.amracare.claims;

import in.amracare.audit.AuditLog;
import in.amracare.claims.ClaimDtos.*;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.identity.StaffNames;
import in.amracare.shared.Ids;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * DEV-060 payers and a stay's pre-authorisation (handbook 9at). Payers are per hospital; a stay has one
 * pre-authorisation, and each answer from the payer is a new insert-only decision (CLAIM_MANAGE). The final bill
 * reads {@link #approval}: the latest decision, if it is an approval.
 */
@Service
public class Preauths {
    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final Clock clock;
    private final Coverages coverages;

    Preauths(JdbcClient jdbc, AuditLog audit, Clock clock, Coverages coverages) {
        this.jdbc = jdbc; this.audit = audit; this.clock = clock; this.coverages = coverages;
    }

    // ---------------------------------------------------------------- payers

    @Transactional(readOnly = true)
    public List<Payer> payers(CurrentUser user, UUID branch) {
        if (!Access.can(user, Permission.CLAIM_MANAGE, branch) && !Access.can(user, Permission.PATIENT_REGISTER, branch))   // DEV-070: the desk adds coverage
            Access.require(user, Permission.BILL_CREATE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return jdbc.sql("SELECT id, name, kind, active FROM payer ORDER BY lower(name)").query((rs, n) -> payer(rs)).list();
    }

    @Transactional
    public Payer addPayer(CurrentUser user, UUID branch, NewPayer in) {
        Access.require(user, Permission.CLAIM_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        UUID id = Ids.newId();
        String name = in.name().strip().replaceAll("\\s+", " ");
        if (name.length() < 2) throw new UserError("bad-name", "Enter the payer's name.");
        try {
            jdbc.sql("INSERT INTO payer (id, tenant_id, name, kind, created_at, created_by) VALUES (?, ?, ?, ?, ?, ?)")
                .params(id, user.tenantId(), name, in.kind().name(), Timestamp.from(clock.instant()), user.userId()).update();
        } catch (DuplicateKeyException e) {
            throw new UserError("payer-exists", "A payer with that name is already set up.");
        }
        audit.record("claims.payer_added", "payer", id, branch, Map.of("name", name, "kind", in.kind().name()));
        return new Payer(id, name, in.kind(), true);
    }

    @Transactional
    public Payer setActive(CurrentUser user, UUID branch, UUID id, PayerActive in) {
        Access.require(user, Permission.CLAIM_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        if (jdbc.sql("UPDATE payer SET active = ? WHERE id = ?").params(in.active(), id).update() == 0)
            throw new UserError("payer-not-found", "That payer was not found.");
        audit.record(in.active() ? "claims.payer_on" : "claims.payer_off", "payer", id, branch, Map.of());
        return jdbc.sql("SELECT id, name, kind, active FROM payer WHERE id = ?").param(id).query((rs, n) -> payer(rs)).single();
    }

    private static Payer payer(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Payer(rs.getObject("id", UUID.class), rs.getString("name"), PayerKind.valueOf(rs.getString("kind")), rs.getBoolean("active"));
    }

    // ---------------------------------------------------------------- pre-authorisation

    @Transactional(readOnly = true)
    public Optional<Preauth> get(CurrentUser user, UUID branch, UUID admissionId) {
        if (!Access.can(user, Permission.CLAIM_MANAGE, branch)) Access.require(user, Permission.BILL_CREATE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        stay(admissionId, branch, false);
        return read(admissionId);
    }

    @Transactional
    public Preauth start(CurrentUser user, UUID branch, UUID admissionId, NewPreauth in) {
        Access.require(user, Permission.CLAIM_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        stay(admissionId, branch, true);
        UUID payerId = in.payerId(), coverageId = null;
        String policy = in.policyNumber() == null ? "" : in.policyNumber().strip();
        if (in.coverageId() != null) {   // DEV-070: from the patient's cover
            UUID patient = jdbc.sql("SELECT patient_id FROM admission WHERE id = ?").param(admissionId).query(UUID.class).single();
            var c = coverages.usable(patient, in.coverageId());
            payerId = c.payerId(); policy = c.memberNumber(); coverageId = c.id();
        } else if (payerId == null || policy.isEmpty()) {
            throw new UserError("preauth-needs-payer", "Choose the patient's cover, or the payer and the policy number.");
        }
        Boolean active = jdbc.sql("SELECT active FROM payer WHERE id = ?").param(payerId).query(Boolean.class).optional()
            .orElseThrow(() -> new UserError("payer-not-found", "That payer was not found."));
        if (!active) throw new UserError("payer-off", "That payer is turned off.");
        if (read(admissionId).isPresent()) throw new UserError("preauth-exists", "This stay already has a pre-authorisation.");
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO preauth (id, tenant_id, facility_id, admission_id, payer_id, policy_number, created_at, created_by, created_name, coverage_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
            .params(id, user.tenantId(), branch, admissionId, payerId, policy, Timestamp.from(clock.instant()), user.userId(),
                StaffNames.of(user), coverageId).update();
        audit.record("claims.preauth_started", "admission", admissionId, branch, Map.of("payer", payerId.toString()));
        copyChecklist(user.tenantId(), id, payerId);
        return read(admissionId).orElseThrow();
    }

    /** DEV-071: the papers a pre-authorisation needs when a hospital has set none of its own. */
    public static final List<Map.Entry<String, Boolean>> STANDARD_PAPERS = List.of(
        Map.entry("Pre-authorisation form signed by the treating doctor", true),
        Map.entry("Policy, scheme or company card", true),
        Map.entry("Patient's photo ID", true),
        Map.entry("Doctor's notes: diagnosis and treatment plan", true),
        Map.entry("Cost estimate", true),
        Map.entry("Investigation reports that support the diagnosis", false));

    private void copyChecklist(UUID tenant, UUID preauth, UUID payerId) {
        record Item(String name, boolean required) {}
        boolean own = jdbc.sql("SELECT count(*) FROM preauth_document_item").query(Long.class).single() > 0;
        List<Item> items = own
            ? jdbc.sql("""
                SELECT name, required FROM preauth_document_item WHERE active AND (payer_id IS NULL OR payer_id = ?)
                 ORDER BY payer_id IS NOT NULL, created_at, id""").param(payerId).query((rs, n) -> new Item(rs.getString(1), rs.getBoolean(2))).list()
            : STANDARD_PAPERS.stream().map(e -> new Item(e.getKey(), e.getValue())).toList();
        int i = 0;
        var seen = new java.util.HashSet<String>();
        for (Item it : items) {
            if (!seen.add(it.name().toLowerCase(java.util.Locale.ROOT))) continue;   // the same paper for every payer and for this one
            jdbc.sql("INSERT INTO preauth_document (id, tenant_id, preauth_id, ordinal, name, required) VALUES (?, ?, ?, ?, ?, ?)")
                .params(Ids.newId(), tenant, preauth, ++i, it.name(), it.required()).update();
        }
    }

    /** DEV-071: a paper is ready (or not after all), with an optional note. */
    @Transactional
    public Preauth tick(CurrentUser user, UUID branch, UUID admissionId, UUID documentId, DocumentTick in) {
        Access.require(user, Permission.CLAIM_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        UUID preauth = open(admissionId, branch);
        String note = in.note() == null || in.note().isBlank() ? null : in.note().strip();
        int n = in.received()
            ? jdbc.sql("UPDATE preauth_document SET received_at = coalesce(received_at, ?), received_by = coalesce(received_by, ?), received_name = coalesce(received_name, ?), note = ? WHERE id = ? AND preauth_id = ?")
                .params(Timestamp.from(clock.instant()), user.userId(), StaffNames.of(user), note, documentId, preauth).update()
            : jdbc.sql("UPDATE preauth_document SET received_at = NULL, received_by = NULL, received_name = NULL, note = ? WHERE id = ? AND preauth_id = ?")
                .params(note, documentId, preauth).update();
        if (n == 0) throw new UserError("document-not-found", "That paper is not on this checklist.");
        audit.record(in.received() ? "claims.preauth_paper_ready" : "claims.preauth_paper_not_ready", "admission", admissionId, branch,
            Map.of("document", documentId.toString()));
        return read(admissionId).orElseThrow();
    }

    /** DEV-071: a paper the payer asked for that is not on the checklist; it is required. */
    @Transactional
    public Preauth addDocument(CurrentUser user, UUID branch, UUID admissionId, NewDocument in) {
        Access.require(user, Permission.CLAIM_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        UUID preauth = open(admissionId, branch);
        int next = jdbc.sql("SELECT coalesce(max(ordinal), 0) + 1 FROM preauth_document WHERE preauth_id = ?").param(preauth).query(Integer.class).single();
        String name = in.name().strip().replaceAll("\\s+", " ");
        try {
            jdbc.sql("INSERT INTO preauth_document (id, tenant_id, preauth_id, ordinal, name, required) VALUES (?, ?, ?, ?, ?, ?)")
                .params(Ids.newId(), user.tenantId(), preauth, next, name, true).update();
        } catch (DuplicateKeyException e) {
            throw new UserError("document-exists", "That paper is already on the checklist.");
        }
        audit.record("claims.preauth_paper_added", "admission", admissionId, branch, Map.of("name", name));
        return read(admissionId).orElseThrow();
    }

    /**
     * DEV-071: send a request to the payer. The first needs every required paper ready; while one waits for an answer no
     * other goes; after an approval it is an enhancement and must ask for more than is approved; after a rejection, a
     * reconsideration.
     */
    @Transactional
    public Preauth request(CurrentUser user, UUID branch, UUID admissionId, NewRequest in) {
        Access.require(user, Permission.CLAIM_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        UUID preauth = open(admissionId, branch);
        Preauth now = read(admissionId).orElseThrow();
        if (now.status() == PreauthStatus.WAITING) throw new UserError("preauth-waiting-answer", "A request is waiting for the payer's answer. Record the answer first.");
        if (now.missingRequired() > 0)
            throw new UserError("documents-missing", "These papers are not ready: " + String.join(", ", now.documents().stream()
                .filter(d -> d.required() && !d.received()).map(Document::name).toList()) + ".");
        long asked = Math.multiplyExact(Long.parseLong(in.requestedRupees()), 100L);
        if (asked <= 0) throw new UserError("bad-amount", "Enter the amount to ask for.");
        RequestKind kind = now.requests().isEmpty() ? RequestKind.INITIAL
            : now.status() == PreauthStatus.REJECTED ? RequestKind.RECONSIDERATION : RequestKind.ENHANCEMENT;
        long approved = new java.math.BigDecimal(now.approved()).movePointRight(2).longValueExact();
        if (kind == RequestKind.ENHANCEMENT && asked <= approved)
            throw new UserError("enhancement-not-more", "An enhancement asks for a new total above the ₹" + now.approved() + " approved.");
        jdbc.sql("""
                INSERT INTO preauth_request (id, tenant_id, preauth_id, seq, kind, requested_paise, reference, note, submitted_at, submitted_by, submitted_name)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
            .params(Ids.newId(), user.tenantId(), preauth, now.requests().size() + 1, kind.name(), asked, blank(in.reference()), blank(in.note()),
                Timestamp.from(clock.instant()), user.userId(), StaffNames.of(user)).update();
        audit.record("claims.preauth_requested", "admission", admissionId, branch, Map.of("kind", kind.name(), "requested", rupees(asked)));
        return read(admissionId).orElseThrow();
    }

    private static String blank(String s) { return s == null || s.isBlank() ? null : s.strip(); }

    /** The stay's pre-authorisation, locked, while it can still change (not after the final bill). */
    private UUID open(UUID admissionId, UUID branch) {
        stay(admissionId, branch, true);
        UUID preauth = jdbc.sql("SELECT id FROM preauth WHERE admission_id = ?").param(admissionId).query(UUID.class).optional()
            .orElseThrow(() -> new UserError("no-preauth", "Start the pre-authorisation first."));
        if (jdbc.sql("SELECT count(*) FROM bill WHERE admission_id = ? AND status = 'FINAL'").param(admissionId).query(Long.class).single() > 0)
            throw new UserError("bill-final", "The final bill is made; a later answer belongs to the claim.");
        return preauth;
    }

    @Transactional
    public Preauth decide(CurrentUser user, UUID branch, UUID admissionId, NewDecision in) {
        Access.require(user, Permission.CLAIM_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        UUID preauth = open(admissionId, branch);
        // DEV-071: an answer answers the request waiting
        UUID request = jdbc.sql("""
                SELECT r.id FROM preauth_request r WHERE r.preauth_id = ? AND NOT EXISTS (SELECT 1 FROM preauth_decision d WHERE d.request_id = r.id)
                 ORDER BY r.seq DESC LIMIT 1""").param(preauth).query(UUID.class).optional()
            .orElseThrow(() -> new UserError("no-request-waiting", "Send the request to the payer first; then record its answer."));
        long approved = Math.multiplyExact(Long.parseLong(in.approvedRupees()), 100L);
        if (in.status() == DecisionStatus.REJECTED && approved != 0) throw new UserError("rejected-amount", "A rejection approves nothing; enter 0.");
        if (in.status() == DecisionStatus.APPROVED && approved <= 0) throw new UserError("bad-amount", "Enter the approved amount.");
        int seq = jdbc.sql("SELECT coalesce(max(seq), 0) + 1 FROM preauth_decision WHERE preauth_id = ?").param(preauth).query(Integer.class).single();
        String note = in.note() == null || in.note().isBlank() ? null : in.note().strip();
        jdbc.sql("""
                INSERT INTO preauth_decision (id, tenant_id, preauth_id, seq, status, approved_paise, reference, note, recorded_at, recorded_by, recorded_name,
                                              request_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
            .params(Ids.newId(), user.tenantId(), preauth, seq, in.status().name(), approved, in.reference().strip(), note, Timestamp.from(clock.instant()),
                user.userId(), StaffNames.of(user), request).update();
        audit.record(in.status() == DecisionStatus.APPROVED ? "claims.preauth_approved" : "claims.preauth_rejected", "admission", admissionId, branch,
            Map.of("seq", seq, "approved", rupees(approved), "reference", in.reference().strip()));
        return read(admissionId).orElseThrow();
    }

    /** DEV-071: the stay's pre-authorisation as it stands, for the bill so far. Needs the tenant scope. */
    public Optional<Preauth> forStay(UUID admissionId) { return read(admissionId); }

    /** The latest decision of the stay's pre-authorisation, if it is an approval. Needs the tenant scope. */
    public Optional<Approval> approval(UUID admissionId) {
        return jdbc.sql("""
                SELECT d.id, p.payer_id, y.name, d.status, d.approved_paise FROM preauth p JOIN payer y ON y.id = p.payer_id
                  JOIN preauth_decision d ON d.preauth_id = p.id
                 WHERE p.admission_id = ? ORDER BY d.seq DESC LIMIT 1""").param(admissionId)
            .query((rs, n) -> rs.getString(4).equals("APPROVED")
                ? Optional.of(new Approval(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getLong(5))) : Optional.<Approval>empty())
            .optional().flatMap(o -> o);
    }

    private Optional<Preauth> read(UUID admissionId) {
        record H(UUID id, Payer payer, String policy, java.time.Instant at, String by) {}
        var h = jdbc.sql("""
                SELECT p.id, p.policy_number, p.created_at, p.created_name, y.id AS payer_id, y.name, y.kind, y.active
                  FROM preauth p JOIN payer y ON y.id = p.payer_id WHERE p.admission_id = ?""").param(admissionId)
            .query((rs, n) -> new H(rs.getObject("id", UUID.class), new Payer(rs.getObject("payer_id", UUID.class), rs.getString("name"),
                PayerKind.valueOf(rs.getString("kind")), rs.getBoolean("active")), rs.getString("policy_number"), rs.getTimestamp("created_at").toInstant(),
                rs.getString("created_name"))).optional();
        if (h.isEmpty()) return Optional.empty();
        var decisions = jdbc.sql("SELECT * FROM preauth_decision WHERE preauth_id = ? ORDER BY seq").param(h.get().id())
            .query((rs, n) -> new Decision(rs.getObject("id", UUID.class), rs.getInt("seq"), DecisionStatus.valueOf(rs.getString("status")),
                rupees(rs.getLong("approved_paise")), rs.getString("reference"), rs.getString("note"), rs.getTimestamp("recorded_at").toInstant(),
                rs.getString("recorded_name"))).list();
        String approved = decisions.isEmpty() ? rupees(0) : decisions.getLast().approved();
        var answered = new java.util.HashSet<>(jdbc.sql("SELECT request_id FROM preauth_decision WHERE preauth_id = ? AND request_id IS NOT NULL")
            .param(h.get().id()).query(UUID.class).list());
        var requests = jdbc.sql("SELECT * FROM preauth_request WHERE preauth_id = ? ORDER BY seq").param(h.get().id())
            .query((rs, n) -> new Request(rs.getObject("id", UUID.class), rs.getInt("seq"), RequestKind.valueOf(rs.getString("kind")),
                rupees(rs.getLong("requested_paise")), rs.getString("reference"), rs.getString("note"), rs.getTimestamp("submitted_at").toInstant(),
                rs.getString("submitted_name"), answered.contains(rs.getObject("id", UUID.class)))).list();
        var documents = jdbc.sql("SELECT * FROM preauth_document WHERE preauth_id = ? ORDER BY ordinal, id").param(h.get().id())
            .query((rs, n) -> new Document(rs.getObject("id", UUID.class), rs.getString("name"), rs.getBoolean("required"), rs.getTimestamp("received_at") != null,
                rs.getTimestamp("received_at") == null ? null : rs.getTimestamp("received_at").toInstant(), rs.getString("received_name"), rs.getString("note"))).list();
        int missing = (int) documents.stream().filter(d -> d.required() && !d.received()).count();
        String requested = requests.isEmpty() ? null : requests.getLast().requested();
        PreauthStatus status = status(requests, decisions);
        return Optional.of(new Preauth(h.get().id(), admissionId, h.get().payer(), h.get().policy(), approved, decisions, h.get().at(), h.get().by(),
            status, requested, requests, documents, missing));
    }

    /** DEV-071: where it stands. Answers recorded before DEV-071 have no request; they still count. */
    static PreauthStatus status(List<Request> requests, List<Decision> decisions) {
        if (!requests.isEmpty() && !requests.getLast().answered()) return PreauthStatus.WAITING;
        if (decisions.isEmpty()) return PreauthStatus.PREPARING;
        Decision last = decisions.getLast();
        if (last.status() == DecisionStatus.REJECTED) return PreauthStatus.REJECTED;
        if (requests.isEmpty()) return PreauthStatus.APPROVED;
        return new java.math.BigDecimal(last.approved()).compareTo(new java.math.BigDecimal(requests.getLast().requested())) >= 0
            ? PreauthStatus.APPROVED : PreauthStatus.PARTLY_APPROVED;
    }

    /** The stay must be at this branch (locked when it is to change). */
    private void stay(UUID admissionId, UUID branch, boolean lock) {
        jdbc.sql("SELECT status FROM admission WHERE id = ? AND facility_id = ?" + (lock ? " FOR UPDATE" : "")).params(admissionId, branch).query(String.class)
            .optional().orElseThrow(() -> new UserError("admission-not-found", "That admission was not found at this branch."));
    }

    static String rupees(long paise) { return java.math.BigDecimal.valueOf(paise, 2).toPlainString(); }
}
