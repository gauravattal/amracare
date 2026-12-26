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
        return read(admissionId).orElseThrow();
    }

    @Transactional
    public Preauth decide(CurrentUser user, UUID branch, UUID admissionId, NewDecision in) {
        Access.require(user, Permission.CLAIM_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        stay(admissionId, branch, true);
        UUID preauth = jdbc.sql("SELECT id FROM preauth WHERE admission_id = ?").param(admissionId).query(UUID.class).optional()
            .orElseThrow(() -> new UserError("no-preauth", "Start the pre-authorisation first."));
        if (jdbc.sql("SELECT count(*) FROM bill WHERE admission_id = ? AND status = 'FINAL'").param(admissionId).query(Long.class).single() > 0)
            throw new UserError("bill-final", "The final bill is made; a later answer belongs to the claim.");
        long approved = Math.multiplyExact(Long.parseLong(in.approvedRupees()), 100L);
        if (in.status() == DecisionStatus.REJECTED && approved != 0) throw new UserError("rejected-amount", "A rejection approves nothing; enter 0.");
        if (in.status() == DecisionStatus.APPROVED && approved <= 0) throw new UserError("bad-amount", "Enter the approved amount.");
        int seq = jdbc.sql("SELECT coalesce(max(seq), 0) + 1 FROM preauth_decision WHERE preauth_id = ?").param(preauth).query(Integer.class).single();
        String note = in.note() == null || in.note().isBlank() ? null : in.note().strip();
        jdbc.sql("""
                INSERT INTO preauth_decision (id, tenant_id, preauth_id, seq, status, approved_paise, reference, note, recorded_at, recorded_by, recorded_name)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
            .params(Ids.newId(), user.tenantId(), preauth, seq, in.status().name(), approved, in.reference().strip(), note, Timestamp.from(clock.instant()),
                user.userId(), StaffNames.of(user)).update();
        audit.record(in.status() == DecisionStatus.APPROVED ? "claims.preauth_approved" : "claims.preauth_rejected", "admission", admissionId, branch,
            Map.of("seq", seq, "approved", rupees(approved), "reference", in.reference().strip()));
        return read(admissionId).orElseThrow();
    }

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
        return Optional.of(new Preauth(h.get().id(), admissionId, h.get().payer(), h.get().policy(), approved, decisions, h.get().at(), h.get().by()));
    }

    /** The stay must be at this branch (locked when it is to change). */
    private void stay(UUID admissionId, UUID branch, boolean lock) {
        jdbc.sql("SELECT status FROM admission WHERE id = ? AND facility_id = ?" + (lock ? " FOR UPDATE" : "")).params(admissionId, branch).query(String.class)
            .optional().orElseThrow(() -> new UserError("admission-not-found", "That admission was not found at this branch."));
    }

    static String rupees(long paise) { return java.math.BigDecimal.valueOf(paise, 2).toPlainString(); }
}
