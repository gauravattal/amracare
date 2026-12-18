package in.amracare.clinical;

import in.amracare.audit.AuditLog;
import in.amracare.clinical.VitalsDtos.*;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.opd.TokenQueue;
import in.amracare.patient.PatientRegistry;
import in.amracare.shared.Ids;
import in.amracare.shared.IstClock;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.stream.Stream;

/**
 * DEV-029 triage vitals (handbook 9l). VITALS_WRITE (nurse, doctor) records a reading for a patient, usually for their
 * OPD token; each value is weighed against the usual range for the patient's age (VitalRanges) and the result is
 * stored with the reading. A reading is never changed: "entered in error" (with a reason) hides it and a new one is
 * taken. The triage list and the doctor's screen show, per token, the newest reading of that visit and its flags
 * (VITALS_WRITE or PATIENT_READ_CLINICAL). Everything is audited.
 */
@Service
public class Vitals {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final JdbcClient jdbc;
    private final PatientRegistry patients;
    private final TokenQueue queue;
    private final AuditLog audit;
    private final Clock clock;
    private final Encounters encounters;

    Vitals(JdbcClient jdbc, PatientRegistry patients, TokenQueue queue, AuditLog audit, Clock clock, Encounters encounters) {
        this.jdbc = jdbc; this.patients = patients; this.queue = queue; this.audit = audit; this.clock = clock; this.encounters = encounters;
    }

    @Transactional
    public Reading record(CurrentUser user, UUID workingBranch, NewVitals in) {
        UUID facility = workingBranch;
        String sessionKey = null;
        if (in.tokenId() != null) {
            var t = queue.token(user.tenantId(), in.tokenId()).orElseThrow(() -> new UserError("token-not-found", "That token was not found."));
            if (!t.patientId().equals(in.patientId())) throw new UserError("token-patient-mismatch", "That token belongs to another patient.");
            sessionKey = queue.sessionKeyOfToken(user.tenantId(), in.tokenId()).orElseThrow();
            facility = queue.lineup(user.tenantId(), sessionKey).orElseThrow().session().facilityId();
        }
        Access.require(user, Permission.VITALS_WRITE, facility);
        var p = patients.clinicalFacts(user.tenantId(), in.patientId())
            .orElseThrow(() -> new UserError("patient-not-found", "That patient record was not found."));
        if (p.mergedInto() != null) throw new UserError("patient-merged", "This record was merged into another; use that one.");
        if ((in.systolic() == null) != (in.diastolic() == null))
            throw new UserError("bp-incomplete", "Give both blood pressure numbers (upper and lower).");
        if (in.systolic() != null && in.systolic() <= in.diastolic())
            throw new UserError("bp-order", "The upper blood pressure number must be higher than the lower one.");
        var reading = new VitalRanges.Reading(in.temperatureC(), in.pulse(), in.respiratoryRate(), in.systolic(), in.diastolic(),
            in.spo2(), in.weightKg(), in.heightCm(), in.glucoseMgDl(), in.glucoseFasting(), in.painScore());
        if (Stream.of(in.temperatureC(), in.pulse(), in.respiratoryRate(), in.systolic(), in.spo2(), in.weightKg(), in.heightCm(),
                in.glucoseMgDl(), in.painScore()).allMatch(Objects::isNull))
            throw new UserError("vitals-empty", "Enter at least one value.");
        Integer ageMonths = ageMonths(p.birthDate(), new IstClock(clock).now().toLocalDate());
        List<VitalRanges.Flag> assessment = VitalRanges.assess(reading, ageMonths);
        VitalRanges.Level worst = VitalRanges.worst(assessment);
        TenantScope.apply(jdbc, user.tenantId());
        UUID id = Ids.newId();
        jdbc.sql("""
            INSERT INTO vitals (id, tenant_id, facility_id, patient_id, queue_token_id, session_key, recorded_at, recorded_by,
                                temperature_c, pulse, respiratory_rate, systolic, diastolic, spo2, weight_kg, height_cm,
                                glucose_mg_dl, glucose_fasting, pain_score, note, age_months, age_estimated, assessment, worst_level)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?)""")
            .params(id, user.tenantId(), facility, in.patientId(), in.tokenId(), sessionKey, Timestamp.from(clock.instant()),
                user.userId(), in.temperatureC(), in.pulse(), in.respiratoryRate(), in.systolic(), in.diastolic(), in.spo2(),
                in.weightKg(), in.heightCm(), in.glucoseMgDl(), in.glucoseMgDl() == null ? null : Boolean.TRUE.equals(in.glucoseFasting()),
                in.painScore(), blankToNull(in.note()), ageMonths, p.birthDateEstimated(), JSON.writeValueAsString(assessment), worst.name())
            .update();
        audit.record("vitals.recorded", "vitals", id, facility, Map.of("patient", in.patientId().toString(), "worst", worst.name(),
            "token", in.tokenId() == null ? "" : in.tokenId().toString()));
        return get(id);
    }

    @Transactional
    public Reading voidReading(CurrentUser user, UUID id, VoidVitals in) {
        TenantScope.apply(jdbc, user.tenantId());
        Reading r = jdbc.sql(SELECT + " WHERE v.id = ?").param(id).query((rs, n) -> reading(rs)).optional()
            .orElseThrow(() -> new UserError("vitals-not-found", "That reading was not found."));
        Access.require(user, Permission.VITALS_WRITE, r.facilityId());
        if (r.voidedAt() != null) throw new UserError("already-voided", "This reading is already marked as entered in error.");
        jdbc.sql("UPDATE vitals SET voided_at = ?, voided_by = ?, void_reason = ? WHERE id = ?")
            .params(Timestamp.from(clock.instant()), user.userId(), in.reason().strip(), id).update();
        audit.record("vitals.voided", "vitals", id, r.facilityId(), Map.of("patient", r.patientId().toString(), "reason", in.reason().strip()));
        return get(id);
    }

    /** Newest first, entered-in-error ones included (marked). All branches of the hospital. */
    @Transactional
    public List<Reading> history(CurrentUser user, UUID branch, UUID patientId, int limit) {
        requireRead(user, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return jdbc.sql(SELECT + " WHERE v.patient_id = ? ORDER BY v.recorded_at DESC LIMIT ?")
            .params(patientId, Math.max(1, Math.min(limit, 100))).query((rs, n) -> reading(rs)).list();
    }

    /** The triage list and the doctor's screen: each token of the session with the newest reading of the visit. */
    @Transactional
    public TriageView triage(CurrentUser user, String sessionKey) {
        var lineup = queue.lineup(user.tenantId(), sessionKey).orElseThrow(() -> new UserError("session-not-found", "That session was not found."));
        requireRead(user, lineup.session().facilityId());
        LocalDate today = new IstClock(clock).now().toLocalDate();
        Instant since = lineup.session().start().minusHours(6).atZone(IstClock.IST).toInstant();
        List<TriageLine> lines = new ArrayList<>();
        var notes = encounters.statesForTokens(user.tenantId(), lineup.tokens().stream().map(TokenQueue.LineupToken::id).toList());
        for (var t : lineup.tokens()) {
            var p = patients.clinicalFacts(user.tenantId(), t.patientId()).orElse(null);
            if (p == null) continue;
            TenantScope.apply(jdbc, user.tenantId());
            Reading latest = jdbc.sql(SELECT + """
                     WHERE v.voided_at IS NULL AND (v.queue_token_id = ? OR (v.patient_id = ? AND v.recorded_at >= ?))
                     ORDER BY v.recorded_at DESC LIMIT 1""")
                .params(t.id(), t.patientId(), Timestamp.from(since)).query((rs, n) -> reading(rs)).optional().orElse(null);
            Integer months = ageMonths(p.birthDate(), today);
            lines.add(new TriageLine(t.id(), t.number(), t.kind(), t.status(), t.ahead(), p.id(), p.fullName(), p.number(), p.sex(),
                months == null ? null : months / 12, months, p.birthDateEstimated(), p.allergies(), latest, notes.get(t.id())));
        }
        return new TriageView(lineup.session(), lineup.queueVersion(), lines);
    }

    /** DEV-032: the visit's newest reading (one linked to the token, or taken for the patient since a time). No permission check. */
    Optional<Reading> latestForVisit(UUID tenantId, UUID tokenId, UUID patientId, Instant since) {
        TenantScope.apply(jdbc, tenantId);
        return jdbc.sql(SELECT + """
                 WHERE v.voided_at IS NULL AND ((?::uuid IS NOT NULL AND v.queue_token_id = ?) OR (v.patient_id = ? AND v.recorded_at >= ?))
                 ORDER BY v.recorded_at DESC LIMIT 1""")
            .params(tokenId, tokenId, patientId, Timestamp.from(since)).query((rs, n) -> reading(rs)).optional();
    }

    /** DEV-031: the newest weight taken for a patient since a time (not entered in error). No permission check. */
    record Weight(java.math.BigDecimal kg, Instant at) {}
    Optional<Weight> latestWeight(UUID tenantId, UUID patientId, Instant since) {
        TenantScope.apply(jdbc, tenantId);
        return jdbc.sql("""
                SELECT weight_kg, recorded_at FROM vitals WHERE patient_id = ? AND voided_at IS NULL AND weight_kg IS NOT NULL
                   AND recorded_at >= ? ORDER BY recorded_at DESC LIMIT 1""")
            .params(patientId, Timestamp.from(since))
            .query((rs, n) -> new Weight(rs.getBigDecimal("weight_kg"), rs.getTimestamp("recorded_at").toInstant())).optional();
    }

    // ---------------------------------------------------------------- helpers

    private static void requireRead(CurrentUser user, UUID facility) {
        if (!Access.can(user, Permission.VITALS_WRITE, facility)) Access.require(user, Permission.PATIENT_READ_CLINICAL, facility);
    }

    static Integer ageMonths(LocalDate birth, LocalDate today) {
        if (birth == null) return null;
        Period p = Period.between(birth, today);
        return Math.max(0, p.getYears() * 12 + p.getMonths());
    }

    private static final String SELECT = "SELECT v.* FROM vitals v ";

    private Reading get(UUID id) {
        return jdbc.sql(SELECT + " WHERE v.id = ?").param(id).query((rs, n) -> reading(rs)).single();
    }

    private static Reading reading(ResultSet rs) throws SQLException {
        BigDecimal w = rs.getBigDecimal("weight_kg"), h = rs.getBigDecimal("height_cm");
        return new Reading(rs.getObject("id", UUID.class), rs.getObject("patient_id", UUID.class), rs.getObject("queue_token_id", UUID.class),
            rs.getString("session_key"), rs.getObject("facility_id", UUID.class), rs.getTimestamp("recorded_at").toInstant(),
            rs.getString("recorded_by"), rs.getBigDecimal("temperature_c"), (Integer) rs.getObject("pulse"),
            (Integer) rs.getObject("respiratory_rate"), (Integer) rs.getObject("systolic"), (Integer) rs.getObject("diastolic"),
            (Integer) rs.getObject("spo2"), w, h, VitalRanges.bmi(w, h), (Integer) rs.getObject("glucose_mg_dl"),
            (Boolean) rs.getObject("glucose_fasting"), (Integer) rs.getObject("pain_score"), rs.getString("note"),
            (Integer) rs.getObject("age_months"), rs.getBoolean("age_estimated"),
            JSON.readValue(rs.getString("assessment"), new TypeReference<List<VitalRanges.Flag>>() {}),
            VitalRanges.Level.valueOf(rs.getString("worst_level")),
            rs.getTimestamp("voided_at") == null ? null : rs.getTimestamp("voided_at").toInstant(),
            rs.getString("voided_by"), rs.getString("void_reason"));
    }

    private static String blankToNull(String s) { return s == null || s.isBlank() ? null : s.strip(); }
}
