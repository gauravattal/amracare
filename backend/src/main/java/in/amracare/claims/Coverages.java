package in.amracare.claims;

import in.amracare.audit.AuditLog;
import in.amracare.claims.ClaimDtos.*;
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

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/**
 * DEV-070 payers' plans and patients' coverage (handbook 9av). Plans: CLAIM_MANAGE sets them up. Coverage: the desk
 * (PATIENT_REGISTER) or claims staff (CLAIM_MANAGE) add it and end it, never edit it; anyone with PATIENT_READ sees it,
 * at registration and at admission. A merged record's coverage shows on the record it was merged into.
 */
@Service
public class Coverages {
    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final Clock clock;

    Coverages(JdbcClient jdbc, AuditLog audit, Clock clock) { this.jdbc = jdbc; this.audit = audit; this.clock = clock; }

    // ---------------------------------------------------------------- plans

    @Transactional(readOnly = true)
    public List<Plan> plans(CurrentUser user, UUID branch, UUID payerId) {
        if (!Access.can(user, Permission.CLAIM_MANAGE, branch) && !Access.can(user, Permission.PATIENT_REGISTER, branch))
            Access.require(user, Permission.BILL_CREATE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        payer(payerId);
        return jdbc.sql("SELECT * FROM payer_plan WHERE payer_id = ? ORDER BY lower(name)").param(payerId).query((rs, n) -> plan(rs)).list();
    }

    @Transactional
    public Plan addPlan(CurrentUser user, UUID branch, UUID payerId, NewPlan in) {
        Access.require(user, Permission.CLAIM_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        payer(payerId);
        String name = clean(in.name());
        if (name.length() < 2) throw new UserError("bad-name", "Enter the plan's name.");
        UUID id = Ids.newId();
        try {
            jdbc.sql("""
                    INSERT INTO payer_plan (id, tenant_id, payer_id, name, room_rent_limit_paise, copay_percent, created_at, created_by)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(id, user.tenantId(), payerId, name, paise(in.roomRentLimitRupees()), in.copayPercent(), Timestamp.from(clock.instant()), user.userId()).update();
        } catch (DuplicateKeyException e) {
            throw new UserError("plan-exists", "This payer already has a plan with that name.");
        }
        audit.record("claims.plan_added", "payer", payerId, branch, Map.of("plan", name));
        return jdbc.sql("SELECT * FROM payer_plan WHERE id = ?").param(id).query((rs, n) -> plan(rs)).single();
    }

    @Transactional
    public Plan changePlan(CurrentUser user, UUID branch, UUID planId, PlanChange in) {
        Access.require(user, Permission.CLAIM_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        if (jdbc.sql("UPDATE payer_plan SET active = ?, room_rent_limit_paise = ?, copay_percent = ? WHERE id = ?")
                .params(in.active(), paise(in.roomRentLimitRupees()), in.copayPercent(), planId).update() == 0)
            throw new UserError("plan-not-found", "That plan was not found.");
        audit.record("claims.plan_changed", "payer_plan", planId, branch, Map.of("active", in.active()));
        return jdbc.sql("SELECT * FROM payer_plan WHERE id = ?").param(planId).query((rs, n) -> plan(rs)).single();
    }

    private static Plan plan(ResultSet rs) throws SQLException {
        long rent = rs.getLong("room_rent_limit_paise"); boolean noRent = rs.wasNull();
        Integer copay = rs.getObject("copay_percent") == null ? null : rs.getInt("copay_percent");
        return new Plan(rs.getObject("id", UUID.class), rs.getObject("payer_id", UUID.class), rs.getString("name"),
            noRent ? null : Preauths.rupees(rent), copay, rs.getBoolean("active"));
    }

    // ---------------------------------------------------------------- coverage

    @Transactional(readOnly = true)
    public List<Coverage> forPatient(CurrentUser user, UUID branch, UUID patientId, boolean includeEnded) {
        Access.require(user, Permission.PATIENT_READ, branch);
        TenantScope.apply(jdbc, user.tenantId());
        patient(patientId, false);
        return read(patientId, includeEnded);
    }

    /** The patient's coverage usable today, current first. Needs the tenant scope. */
    public List<Coverage> current(UUID patientId) {
        return read(patientId, false).stream().filter(c -> c.state() == CoverageState.CURRENT).toList();
    }

    @Transactional
    public Coverage add(CurrentUser user, UUID branch, UUID patientId, NewCoverage in) {
        if (!Access.can(user, Permission.CLAIM_MANAGE, branch)) Access.require(user, Permission.PATIENT_REGISTER, branch);
        TenantScope.apply(jdbc, user.tenantId());
        patient(patientId, true);
        if (!payer(in.payerId())) throw new UserError("payer-off", "That payer is turned off.");
        if (in.planId() != null) {
            var plan = jdbc.sql("SELECT payer_id, active FROM payer_plan WHERE id = ?").param(in.planId())
                .query((rs, n) -> new Object[]{rs.getObject(1, UUID.class), rs.getBoolean(2)}).optional()
                .orElseThrow(() -> new UserError("plan-not-found", "That plan was not found."));
            if (!plan[0].equals(in.payerId())) throw new UserError("plan-not-payers", "That plan belongs to another payer.");
            if (!(Boolean) plan[1]) throw new UserError("plan-off", "That plan is turned off.");
        }
        String holder = in.holderName() == null || in.holderName().isBlank() ? null : clean(in.holderName());
        if (in.relation() == Relation.SELF && holder != null) holder = null;
        if (in.relation() != Relation.SELF && (holder == null || holder.length() < 2))
            throw new UserError("holder-needed", "Enter the name of the person whose cover this is.");
        if (in.validFrom() != null && in.validTo() != null && in.validTo().isBefore(in.validFrom()))
            throw new UserError("bad-dates", "The cover ends before it starts.");
        UUID id = Ids.newId();
        try {
            jdbc.sql("""
                    INSERT INTO patient_coverage (id, tenant_id, patient_id, payer_id, plan_id, member_number, relation, holder_name, valid_from, valid_to,
                                                  sum_insured_paise, created_at, created_by, created_name)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(id, user.tenantId(), patientId, in.payerId(), in.planId(), in.memberNumber().strip(), in.relation().name(), holder,
                    in.validFrom(), in.validTo(), paise(in.sumInsuredRupees()), Timestamp.from(clock.instant()), user.userId(), StaffNames.of(user)).update();
        } catch (DuplicateKeyException e) {
            throw new UserError("coverage-exists", "This card is already on the patient's record.");
        }
        audit.record("claims.coverage_added", "patient", patientId, branch, Map.of("payer", in.payerId().toString()));
        return read(patientId, true).stream().filter(c -> c.id().equals(id)).findFirst().orElseThrow();
    }

    @Transactional
    public Coverage end(CurrentUser user, UUID branch, UUID patientId, UUID coverageId, EndCoverage in) {
        if (!Access.can(user, Permission.CLAIM_MANAGE, branch)) Access.require(user, Permission.PATIENT_REGISTER, branch);
        TenantScope.apply(jdbc, user.tenantId());
        patient(patientId, false);
        int n = jdbc.sql("""
                UPDATE patient_coverage SET ended_at = ?, ended_by = ?, ended_name = ?, ended_reason = ?
                 WHERE id = ? AND ended_at IS NULL AND (patient_id = ? OR patient_id IN (SELECT id FROM patient WHERE merged_into = ?))""")
            .params(Timestamp.from(clock.instant()), user.userId(), StaffNames.of(user), in.reason().strip(), coverageId, patientId, patientId).update();
        if (n == 0) throw new UserError("coverage-not-found", "That cover is not on this record, or is already ended.");
        audit.record("claims.coverage_ended", "patient", patientId, branch, Map.of("coverage", coverageId.toString(), "reason", in.reason().strip()));
        return read(patientId, true).stream().filter(c -> c.id().equals(coverageId)).findFirst().orElseThrow();
    }

    /** One coverage, for a pre-authorisation: must be the patient's (or a record merged into it) and usable today. */
    Coverage usable(UUID patientId, UUID coverageId) {
        return current(patientId).stream().filter(c -> c.id().equals(coverageId)).findFirst()
            .orElseThrow(() -> new UserError("coverage-not-usable", "That cover is not this patient's, or is not valid today."));
    }

    private List<Coverage> read(UUID patientId, boolean includeEnded) {
        LocalDate today = new IstClock(clock).today();
        return jdbc.sql("""
                SELECT c.*, y.name AS payer_name, y.kind AS payer_kind, l.name AS plan_name, l.room_rent_limit_paise, l.copay_percent
                  FROM patient_coverage c JOIN payer y ON y.id = c.payer_id LEFT JOIN payer_plan l ON l.id = c.plan_id
                 WHERE (c.patient_id = ? OR c.patient_id IN (SELECT id FROM patient WHERE merged_into = ?))""" + (includeEnded ? "" : " AND c.ended_at IS NULL") + " " + """
                 ORDER BY c.ended_at IS NOT NULL, c.created_at DESC, c.id""").params(patientId, patientId)
            .query((rs, n) -> {
                LocalDate from = rs.getObject("valid_from", LocalDate.class), to = rs.getObject("valid_to", LocalDate.class);
                Instant ended = ts(rs, "ended_at");
                CoverageState state = ended != null ? CoverageState.ENDED : from != null && today.isBefore(from) ? CoverageState.NOT_YET
                    : to != null && today.isAfter(to) ? CoverageState.EXPIRED : CoverageState.CURRENT;
                long rent = rs.getLong("room_rent_limit_paise"); boolean noRent = rs.wasNull();
                long sum = rs.getLong("sum_insured_paise"); boolean noSum = rs.wasNull();
                return new Coverage(rs.getObject("id", UUID.class), rs.getObject("patient_id", UUID.class), rs.getObject("payer_id", UUID.class),
                    rs.getString("payer_name"), PayerKind.valueOf(rs.getString("payer_kind")), rs.getObject("plan_id", UUID.class), rs.getString("plan_name"),
                    noRent ? null : Preauths.rupees(rent), rs.getObject("copay_percent") == null ? null : rs.getInt("copay_percent"),
                    rs.getString("member_number"), Relation.valueOf(rs.getString("relation")), rs.getString("holder_name"), from, to,
                    noSum ? null : Preauths.rupees(sum), state, ts(rs, "created_at"), rs.getString("created_name"), ended, rs.getString("ended_name"),
                    rs.getString("ended_reason"));
            }).list();
    }

    private static Instant ts(ResultSet rs, String col) throws SQLException {
        Timestamp t = rs.getTimestamp(col);
        return t == null ? null : t.toInstant();
    }

    /** The payer exists; true if it is on. */
    private boolean payer(UUID payerId) {
        return jdbc.sql("SELECT active FROM payer WHERE id = ?").param(payerId).query(Boolean.class).optional()
            .orElseThrow(() -> new UserError("payer-not-found", "That payer was not found."));
    }

    private void patient(UUID patientId, boolean toChange) {
        UUID merged = jdbc.sql("SELECT merged_into FROM patient WHERE id = ?").param(patientId)
            .query((rs, n) -> Optional.ofNullable(rs.getObject(1, UUID.class))).optional()
            .orElseThrow(() -> new UserError("patient-not-found", "That patient was not found.")).orElse(null);
        if (toChange && merged != null) throw new UserError("patient-merged", "This record was merged into another; add the cover there.");
    }

    private static Long paise(String rupees) {
        if (rupees == null || rupees.isBlank()) return null;
        long r = Long.parseLong(rupees);
        return r == 0 ? null : Math.multiplyExact(r, 100L);
    }

    private static String clean(String s) { return s.strip().replaceAll("\\s+", " "); }
}
