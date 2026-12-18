package in.amracare.clinical;

import in.amracare.audit.AuditLog;
import in.amracare.clinical.PrescriptionChecks.*;
import in.amracare.clinical.PrescriptionDtos.*;
import in.amracare.formulary.DrugDtos.DoseUnit;
import in.amracare.formulary.DrugDtos.Route;
import in.amracare.formulary.DrugFacts;
import in.amracare.formulary.Formulary;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.identity.StaffNames;
import in.amracare.patient.PatientRegistry;
import in.amracare.shared.Ids;
import in.amracare.shared.IstClock;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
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

/**
 * DEV-031 prescriptions on a visit (handbook 9n). One prescription per encounter; every save (draft, signature,
 * revision) is a new version with all its items, and nothing is changed or deleted (the database grants no UPDATE or
 * DELETE). Each save runs {@link PrescriptionChecks} against the patient's allergies, age, latest weight (vitals in the
 * last 30 days) and their other prescriptions still being taken, and stores what was found with each item. Signing
 * needs an override reason on every line with a hard stop (EC-17, EC-18). After signing, a change is a new signed
 * version with a reason, and {@link PrescriptionSigned} tells the pharmacy to check again (EC-19).
 * Writing: PRESCRIPTION_WRITE at the visit's branch. Reading: PRESCRIPTION_WRITE, PATIENT_READ_CLINICAL or DISPENSE.
 */
@Service
public class Prescriptions {
    static final Duration WEIGHT_RECENT = Duration.ofDays(30);
    static final int OPEN_ENDED_DAYS = 30;     // a medicine without a duration counts as being taken for 30 days (EC-20)
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final JdbcClient jdbc;
    private final Encounters encounters;
    private final Vitals vitals;
    private final PatientRegistry patients;
    private final Formulary formulary;
    private final AuditLog audit;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    Prescriptions(JdbcClient jdbc, Encounters encounters, Vitals vitals, PatientRegistry patients, Formulary formulary, AuditLog audit,
                  ApplicationEventPublisher events, Clock clock) {
        this.jdbc = jdbc; this.encounters = encounters; this.vitals = vitals; this.patients = patients; this.formulary = formulary;
        this.audit = audit; this.events = events; this.clock = clock;
    }

    @Transactional
    public Optional<Prescription> get(CurrentUser user, UUID encounterId) {
        TenantScope.apply(jdbc, user.tenantId());
        var e = encounters.head(encounterId);
        requireRead(user, e.facilityId());
        return rxId(encounterId).map(id -> view(id, e));
    }

    /** The checks for a list the doctor is writing, without saving. */
    @Transactional
    public RxCheckResult check(CurrentUser user, UUID encounterId, RxCheckRequest in) {
        TenantScope.apply(jdbc, user.tenantId());
        var e = encounters.head(encounterId);
        Access.require(user, Permission.PRESCRIPTION_WRITE, e.facilityId());
        TenantScope.apply(jdbc, user.tenantId());
        Set<UUID> previous = previousDrugs(rxId(encounterId).orElse(null));
        return evaluate(user.tenantId(), e, in.items(), previous).result();
    }

    @Transactional
    public Prescription save(CurrentUser user, UUID encounterId, SaveRx in) {
        TenantScope.apply(jdbc, user.tenantId());
        var e = encounters.head(encounterId);
        Access.require(user, Permission.PRESCRIPTION_WRITE, e.facilityId());
        TenantScope.apply(jdbc, user.tenantId());
        UUID rxId = rxId(encounterId).orElse(null);
        List<RxVersion> versions = rxId == null ? List.of() : versions(rxId);
        int latest = versions.isEmpty() ? 0 : versions.getFirst().version();
        if (in.baseVersion() != latest)
            throw new UserError("prescription-changed", "Someone else saved this prescription just now. Look at the newest version and try again.");
        boolean wasSigned = versions.stream().anyMatch(v -> v.status() == RxStatus.SIGNED);
        boolean sign = Boolean.TRUE.equals(in.sign());
        String reason = blankToNull(in.reason());
        if (wasSigned && !sign)
            throw new UserError("amend-must-sign", "A signed prescription can only be changed by signing the new version.");
        if (wasSigned && reason == null)
            throw new UserError("reason-required", "This prescription is signed. Give a reason for the change; the pharmacy will be told to check again.");

        Evaluated ev = evaluate(user.tenantId(), e, in.items(), previousDrugs(rxId));
        if (wasSigned && sameItems(versions.getFirst().items(), ev.items()))
            throw new UserError("prescription-unchanged", "Nothing was changed.");
        if (sign) {
            for (int i = 0; i < ev.items().size(); i++) {
                if (ev.result().lines().get(i).needsOverride())
                    throw new UserError("override-required", "Line " + (i + 1) + " (" + ev.items().get(i).drugName()
                        + ") has a safety stop. Change it, or give a reason to override, before signing.");
            }
        }
        TenantScope.apply(jdbc, user.tenantId());
        Instant now = clock.instant();
        if (rxId == null) {
            rxId = Ids.newId();
            try {
                jdbc.sql("INSERT INTO prescription (id, tenant_id, facility_id, encounter_id, patient_id, created_at, created_by) VALUES (?, ?, ?, ?, ?, ?, ?)")
                    .params(rxId, user.tenantId(), e.facilityId(), encounterId, e.patientId(), Timestamp.from(now), user.userId()).update();
            } catch (DuplicateKeyException x) {
                throw new UserError("prescription-changed", "Someone else saved this prescription just now. Look at the newest version and try again.");
            }
        }
        UUID versionId = Ids.newId();
        var r = ev.result();
        try {
            jdbc.sql("""
                INSERT INTO prescription_version (id, tenant_id, prescription_id, version, status, written_at, written_by, written_by_name,
                                                  reason, weight_kg, weight_at, age_months)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(versionId, user.tenantId(), rxId, latest + 1, sign ? "SIGNED" : "DRAFT", Timestamp.from(now), user.userId(),
                    StaffNames.of(user), reason, r.weightKg(), r.weightAt() == null ? null : Timestamp.from(r.weightAt()), r.ageMonths())
                .update();
        } catch (DuplicateKeyException x) {
            throw new UserError("prescription-changed", "Someone else saved this prescription just now. Look at the newest version and try again.");
        }
        List<String> overrides = new ArrayList<>();
        for (RxItem it : ev.items()) {
            jdbc.sql("""
                INSERT INTO prescription_item (id, tenant_id, version_id, line, drug_id, drug_name, form, strength, ingredients, dose, dose_unit,
                                               frequency, duration_days, route, timing, instructions, issues, override_reason)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?)""")
                .params(Ids.newId(), user.tenantId(), versionId, it.line(), it.drugId(), it.drugName(), it.form(), it.strength(),
                    it.ingredients().toArray(String[]::new), it.dose(), it.doseUnit().name(), it.frequency().name(), it.durationDays(),
                    it.route().name(), it.timing().name(), it.instructions(), JSON.writeValueAsString(it.issues()), it.overrideReason())
                .update();
            if (it.overrideReason() != null)
                overrides.add(it.drugName() + ": " + it.issues().stream().filter(x -> x.severity() == Severity.STOP).map(x -> x.code().name()).toList()
                    + " — " + it.overrideReason());
        }
        String action = sign ? (wasSigned ? "prescription.revised" : "prescription.signed") : "prescription.saved";
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("patient", e.patientId().toString());
        details.put("version", latest + 1);
        details.put("items", ev.items().size());
        if (!overrides.isEmpty()) details.put("overrides", overrides);
        if (reason != null) details.put("reason", reason);
        audit.record(action, "prescription", rxId, e.facilityId(), details);
        if (sign) events.publishEvent(new PrescriptionSigned(user.tenantId(), rxId, encounterId, e.patientId(), e.facilityId(), latest + 1, wasSigned));
        return view(rxId, e);
    }

    // ---------------------------------------------------------------- checks

    private record Evaluated(RxCheckResult result, List<RxItem> items) {}

    private Evaluated evaluate(UUID tenantId, Encounters.Head e, List<RxItemInput> inputs, Set<UUID> previousDrugs) {
        Map<UUID, DrugFacts> drugs = formulary.facts(tenantId, inputs.stream().map(RxItemInput::drugId).toList());
        for (RxItemInput i : inputs) {
            DrugFacts d = drugs.get(i.drugId());
            if (d == null) throw new UserError("drug-not-found", "A medicine on this prescription is not in the hospital's list.");
            if (!d.active() && !previousDrugs.contains(d.id()))
                throw new UserError("drug-inactive", d.label() + " has been taken off the hospital's list. Choose another medicine.");
        }
        var p = patients.clinicalFacts(tenantId, e.patientId()).orElseThrow(() -> new UserError("patient-not-found", "That patient was not found."));
        LocalDate today = new IstClock(clock).today();
        Integer months = Vitals.ageMonths(p.birthDate(), today);
        var weight = vitals.latestWeight(tenantId, e.patientId(), clock.instant().minus(WEIGHT_RECENT)).orElse(null);
        TenantScope.apply(jdbc, tenantId);
        List<Active> others = activeElsewhere(e.patientId(), e.id(), today);
        List<Line> lines = inputs.stream().map(i -> new Line(drugs.get(i.drugId()), i.dose(), i.frequency())).toList();
        var found = PrescriptionChecks.check(lines, new PatientFacts(p.allergies(), months, weight == null ? null : weight.kg()), others);
        List<RxCheckedLine> checked = new ArrayList<>();
        List<RxItem> items = new ArrayList<>();
        for (int n = 0; n < inputs.size(); n++) {
            RxItemInput i = inputs.get(n);
            DrugFacts d = drugs.get(i.drugId());
            List<Issue> issues = found.get(n);
            boolean stop = issues.stream().anyMatch(x -> x.severity() == Severity.STOP);
            String override = stop ? blankToNull(i.overrideReason()) : null;
            checked.add(new RxCheckedLine(n + 1, d.id(), d.label(), d.doseUnit(), issues, stop && override == null));
            items.add(new RxItem(n + 1, d.id(), d.label(), d.form().name(), d.strength(), d.ingredients(), i.dose().stripTrailingZeros(),
                d.doseUnit(), i.frequency(), i.durationDays(), i.route() == null ? d.defaultRoute() : i.route(),
                i.timing() == null ? Timing.ANY : i.timing(), blankToNull(i.instructions()), issues, override));
        }
        return new Evaluated(new RxCheckResult(weight == null ? null : weight.kg(), weight == null ? null : weight.at(), months,
            p.allergies(), checked), items);
    }

    /** EC-20: medicines from this patient's other signed prescriptions (any doctor, any branch) still being taken today. */
    private List<Active> activeElsewhere(UUID patientId, UUID encounterId, LocalDate today) {
        record Row(String drug, List<String> ingredients, String doctor, Instant signedAt, Integer days) {}
        List<Row> rows = jdbc.sql("""
                SELECT i.drug_name, i.ingredients, v.written_by_name, v.written_at, i.duration_days
                  FROM prescription p
                  JOIN LATERAL (SELECT * FROM prescription_version x WHERE x.prescription_id = p.id AND x.status = 'SIGNED'
                                ORDER BY x.version DESC LIMIT 1) v ON true
                  JOIN prescription_item i ON i.version_id = v.id
                 WHERE p.patient_id = ? AND p.encounter_id <> ? AND v.written_at > ?""")
            .params(patientId, encounterId, Timestamp.from(clock.instant().minus(Duration.ofDays(400))))
            .query((rs, n) -> new Row(rs.getString(1), List.of((String[]) rs.getArray(2).getArray()), rs.getString(3),
                rs.getTimestamp(4).toInstant(), (Integer) rs.getObject(5)))
            .list();
        List<Active> out = new ArrayList<>();
        for (Row r : rows) {
            LocalDate start = r.signedAt().atZone(IstClock.IST).toLocalDate();
            int days = r.days() == null ? OPEN_ENDED_DAYS : r.days();
            if (start.plusDays(days).isAfter(today)) out.add(new Active(r.drug(), r.ingredients(), r.doctor()));
        }
        return out;
    }

    // ---------------------------------------------------------------- reading

    private Optional<UUID> rxId(UUID encounterId) {
        return jdbc.sql("SELECT id FROM prescription WHERE encounter_id = ?").param(encounterId).query(UUID.class).optional();
    }

    private Set<UUID> previousDrugs(UUID rxId) {
        if (rxId == null) return Set.of();
        return new HashSet<>(jdbc.sql("""
                SELECT i.drug_id FROM prescription_item i JOIN prescription_version v ON v.id = i.version_id
                 WHERE v.prescription_id = ?""").param(rxId).query(UUID.class).list());
    }

    private Prescription view(UUID rxId, Encounters.Head e) {
        List<RxVersion> versions = versions(rxId);
        RxVersion signed = versions.stream().filter(v -> v.status() == RxStatus.SIGNED).findFirst().orElse(null);
        long signedCount = versions.stream().filter(v -> v.status() == RxStatus.SIGNED).count();
        RxState state = signedCount == 0 ? RxState.DRAFT : signedCount == 1 ? RxState.SIGNED : RxState.REVISED;
        return new Prescription(rxId, e.id(), e.patientId(), e.facilityId(), state, versions.getFirst(), signed, versions, signed != null);
    }

    private List<RxVersion> versions(UUID rxId) {
        record V(UUID id, RxVersion v) {}
        List<V> vs = jdbc.sql("SELECT * FROM prescription_version WHERE prescription_id = ? ORDER BY version DESC").param(rxId)
            .query((rs, n) -> new V(rs.getObject("id", UUID.class), new RxVersion(rs.getInt("version"), RxStatus.valueOf(rs.getString("status")),
                rs.getTimestamp("written_at").toInstant(), rs.getString("written_by"), rs.getString("written_by_name"), rs.getString("reason"),
                rs.getBigDecimal("weight_kg"), rs.getTimestamp("weight_at") == null ? null : rs.getTimestamp("weight_at").toInstant(),
                (Integer) rs.getObject("age_months"), List.of()))).list();
        Map<UUID, List<RxItem>> items = new HashMap<>();
        jdbc.sql("""
                SELECT i.* FROM prescription_item i JOIN prescription_version v ON v.id = i.version_id
                 WHERE v.prescription_id = ? ORDER BY i.line""").param(rxId)
            .query((rs, n) -> Map.entry(rs.getObject("version_id", UUID.class), item(rs))).list()
            .forEach(en -> items.computeIfAbsent(en.getKey(), k -> new ArrayList<>()).add(en.getValue()));
        return vs.stream().map(x -> new RxVersion(x.v().version(), x.v().status(), x.v().writtenAt(), x.v().writtenBy(), x.v().writtenByName(),
            x.v().reason(), x.v().weightKg(), x.v().weightAt(), x.v().ageMonths(), items.getOrDefault(x.id(), List.of()))).toList();
    }

    private static RxItem item(ResultSet rs) throws SQLException {
        return new RxItem(rs.getInt("line"), rs.getObject("drug_id", UUID.class), rs.getString("drug_name"), rs.getString("form"),
            rs.getString("strength"), List.of((String[]) rs.getArray("ingredients").getArray()), rs.getBigDecimal("dose").stripTrailingZeros(),
            DoseUnit.valueOf(rs.getString("dose_unit")), Frequency.valueOf(rs.getString("frequency")), (Integer) rs.getObject("duration_days"),
            Route.valueOf(rs.getString("route")), Timing.valueOf(rs.getString("timing")), rs.getString("instructions"),
            JSON.readValue(rs.getString("issues"), new TypeReference<List<Issue>>() {}), rs.getString("override_reason"));
    }

    private static boolean sameItems(List<RxItem> a, List<RxItem> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            RxItem x = a.get(i), y = b.get(i);
            if (!x.drugId().equals(y.drugId()) || x.dose().compareTo(y.dose()) != 0 || x.frequency() != y.frequency()
                || !Objects.equals(x.durationDays(), y.durationDays()) || x.route() != y.route() || x.timing() != y.timing()
                || !Objects.equals(x.instructions(), y.instructions()) || !Objects.equals(x.overrideReason(), y.overrideReason())) return false;
        }
        return true;
    }

    private static String blankToNull(String s) { return s == null || s.isBlank() ? null : s.strip(); }

    private static void requireRead(CurrentUser user, UUID facility) {
        for (Permission p : List.of(Permission.PRESCRIPTION_WRITE, Permission.DISPENSE))
            if (Access.can(user, p, facility)) return;
        Access.require(user, Permission.PATIENT_READ_CLINICAL, facility);
    }
}
