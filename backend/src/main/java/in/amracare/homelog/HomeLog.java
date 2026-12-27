package in.amracare.homelog;

import in.amracare.audit.AuditLog;
import in.amracare.homelog.HomeLogDtos.*;
import in.amracare.identity.*;
import in.amracare.patient.PatientRecords;
import in.amracare.shared.Ids;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * DEV-092 (handbook 9bi): the patient (or a guardian) logs home BP and sugar for a record the verified number may
 * open; the doctor sees the trend in the consultation (PATIENT_READ_CLINICAL). Each reading is marked against the
 * usual adult targets only as a hint to look; the doctor decides.
 */
@Service
public class HomeLog {
    private final JdbcClient jdbc;
    private final PatientRecords records;
    private final AuditLog audit;
    private final Clock clock;
    private final TransactionTemplate tx;

    HomeLog(JdbcClient jdbc, PatientRecords records, AuditLog audit, Clock clock, PlatformTransactionManager txm) {
        this.jdbc = jdbc; this.records = records; this.audit = audit; this.clock = clock; this.tx = new TransactionTemplate(txm);
    }

    private UUID tenantFor(PatientUser u, UUID patient) {
        return records.tenantOf(u.phone(), patient).orElseThrow(() -> new UserError("patient-not-found", "This record is not open to your mobile number.")).tenantId();
    }

    // ---------------------------------------------------------------- the patient app

    public Reading add(PatientUser u, UUID patient, NewReading in) {
        if (in.kind() == Kind.BP && (in.systolic() == null || in.diastolic() == null || in.systolic() <= in.diastolic()))
            throw new UserError("bad-bp", "Enter both BP numbers; the upper one is the bigger.");
        if (in.kind() == Kind.SUGAR && (in.glucoseMgDl() == null || in.glucoseWhen() == null))
            throw new UserError("bad-sugar", "Enter the sugar and when it was measured.");
        Instant now = clock.instant();
        if (in.measuredAt().isAfter(now.plus(Duration.ofMinutes(5)))) throw new UserError("bad-time", "The time is in the future.");
        if (in.measuredAt().isBefore(now.minus(Duration.ofDays(30)))) throw new UserError("bad-time", "Enter readings from the last 30 days only.");
        UUID tenant = tenantFor(u, patient);
        return tx.execute(s -> {
            TenantScope.apply(jdbc, tenant);
            UUID id = Ids.newId();
            boolean bp = in.kind() == Kind.BP;
            jdbc.sql("""
                    INSERT INTO home_reading (id, tenant_id, patient_id, kind, systolic, diastolic, pulse, glucose_mg_dl, glucose_when, measured_at, note, entered_at, entered_by)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(id, tenant, patient, in.kind().name(), bp ? in.systolic() : null, bp ? in.diastolic() : null, bp ? in.pulse() : null,
                    bp ? null : in.glucoseMgDl(), bp ? null : in.glucoseWhen().name(), Timestamp.from(in.measuredAt()),
                    in.note() == null || in.note().isBlank() ? null : in.note().strip(), Timestamp.from(now), "patient:" + u.userId()).update();
            return one(id);
        });
    }

    public List<Reading> mine(PatientUser u, UUID patient) {
        UUID tenant = tenantFor(u, patient);
        return tx.execute(s -> { TenantScope.apply(jdbc, tenant); return readings(patient, 90); });
    }

    public void remove(PatientUser u, UUID patient, UUID id) {
        UUID tenant = tenantFor(u, patient);
        tx.executeWithoutResult(s -> {
            TenantScope.apply(jdbc, tenant);
            if (jdbc.sql("SELECT count(*) FROM home_reading WHERE id = ? AND patient_id = ?").params(id, patient).query(Long.class).single() == 0)
                throw new UserError("reading-not-found", "That reading is not on this record.");
            jdbc.sql("INSERT INTO home_reading_removed (reading_id, tenant_id, removed_at, removed_by) VALUES (?, ?, ?, ?) ON CONFLICT DO NOTHING")
                .params(id, tenant, Timestamp.from(clock.instant()), "patient:" + u.userId()).update();
        });
    }

    // ---------------------------------------------------------------- the doctor

    @Transactional
    public Trend trend(CurrentUser user, UUID branch, UUID patient, int days) {
        Access.require(user, Permission.PATIENT_READ_CLINICAL, branch);
        TenantScope.apply(jdbc, user.tenantId());
        int d = Math.max(7, Math.min(days, 180));
        var list = readings(patient, d);
        audit.record("home_readings.viewed", "patient", patient, branch, Map.of("days", d));
        audit.recordRead(patient, branch, "home-readings", "treatment");   // DEV-093 (EC-09)
        Timestamp t7 = Timestamp.from(clock.instant().minus(Duration.ofDays(7))), t30 = Timestamp.from(clock.instant().minus(Duration.ofDays(30)));
        var bp7 = jdbc.sql(LIVE + " AND kind = 'BP' AND measured_at >= ?").params(patient, t7)
            .query((rs, n) -> new Bp(rs.getInt("n"), (Double) rs.getObject("s"), (Double) rs.getObject("d"))).single();
        var bp30 = jdbc.sql(LIVE + " AND kind = 'BP' AND measured_at >= ?").params(patient, t30)
            .query((rs, n) -> new Bp(rs.getInt("n"), (Double) rs.getObject("s"), (Double) rs.getObject("d"))).single();
        Double fasting = jdbc.sql("""
                SELECT avg(glucose_mg_dl)::float8 FROM home_reading r WHERE patient_id = ? AND kind = 'SUGAR' AND glucose_when = 'FASTING' AND measured_at >= ?
                   AND NOT EXISTS (SELECT 1 FROM home_reading_removed x WHERE x.reading_id = r.id)""").params(patient, t30).query(Double.class).single();
        var last30 = list.stream().filter(r -> !r.measuredAt().isBefore(t30.toInstant())).toList();
        int bpHigh = (int) last30.stream().filter(r -> r.kind() == Kind.BP && r.level() == Level.HIGH).count();
        int sugarHigh = (int) last30.stream().filter(r -> r.kind() == Kind.SUGAR && r.level() == Level.HIGH).count();
        return new Trend(d, list, bp7.n(), avg(bp7), avg(bp30), bpHigh, fasting == null ? null : String.valueOf(Math.round(fasting)), sugarHigh,
            list.isEmpty() ? null : list.getFirst().measuredAt());
    }

    record Bp(int n, Double s, Double dia) {}

    private static String avg(Bp b) {
        return b.n() == 0 || b.s() == null ? null : Math.round(b.s()) + "/" + Math.round(b.dia());
    }

    // ---------------------------------------------------------------- helpers (tenant applied)

    private static final String LIVE = """
            SELECT count(*) AS n, avg(systolic)::float8 AS s, avg(diastolic)::float8 AS d FROM home_reading r WHERE patient_id = ?
               AND NOT EXISTS (SELECT 1 FROM home_reading_removed x WHERE x.reading_id = r.id)""";

    private List<Reading> readings(UUID patient, int days) {
        return jdbc.sql("""
                SELECT * FROM home_reading r WHERE patient_id = ? AND measured_at >= ? AND NOT EXISTS (SELECT 1 FROM home_reading_removed x WHERE x.reading_id = r.id)
                 ORDER BY measured_at DESC LIMIT 500""").params(patient, Timestamp.from(clock.instant().minus(Duration.ofDays(days))))
            .query((rs, n) -> reading(rs)).list();
    }

    private Reading one(UUID id) { return jdbc.sql("SELECT * FROM home_reading WHERE id = ?").param(id).query((rs, n) -> reading(rs)).single(); }

    static Reading reading(ResultSet rs) throws SQLException {
        Kind k = Kind.valueOf(rs.getString("kind"));
        Integer sys = (Integer) rs.getObject("systolic"), dia = (Integer) rs.getObject("diastolic"), glu = (Integer) rs.getObject("glucose_mg_dl");
        String when = rs.getString("glucose_when");
        GlucoseWhen w = when == null ? null : GlucoseWhen.valueOf(when);
        return new Reading(rs.getObject("id", UUID.class), k, sys, dia, (Integer) rs.getObject("pulse"), glu, w, rs.getTimestamp("measured_at").toInstant(),
            rs.getString("note"), level(k, sys, dia, glu, w));
    }

    /** The usual adult targets, as a hint only. */
    static Level level(Kind k, Integer sys, Integer dia, Integer glu, GlucoseWhen w) {
        if (k == Kind.BP) return sys >= 140 || dia >= 90 ? Level.HIGH : sys < 90 || dia < 60 ? Level.LOW : Level.OK;
        if (glu < 70) return Level.LOW;
        return (w == GlucoseWhen.FASTING ? glu >= 126 : glu >= 200) ? Level.HIGH : Level.OK;
    }
}
