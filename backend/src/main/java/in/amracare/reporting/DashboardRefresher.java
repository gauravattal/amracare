package in.amracare.reporting;

import in.amracare.shared.IstClock;
import in.amracare.tenancy.TenantScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * DEV-044: keeps the dashboard's summary tables (V31) up to date. Every amracare.dashboard.refresh-every (5 minutes)
 * it recomputes, for each hospital in dash_tenant, the last amracare.dashboard.recheck-days days (3: tokens marked
 * done or no-show after the day, late payments and credit notes land in the right day) and the standing dues and
 * advances. A hospital never refreshed gets its whole history first. Each hospital is refreshed in its own
 * transaction, inside its tenant scope, so row-level security applies to every read and write; a per-hospital
 * advisory lock stops two servers doing the same work at once.
 */
@Component
class DashboardRefresher {
    private static final Logger log = LoggerFactory.getLogger(DashboardRefresher.class);
    static final String IST = "'Asia/Kolkata'";
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final int recheckDays;

    DashboardRefresher(JdbcClient jdbc, PlatformTransactionManager txm, Clock clock, @Value("${amracare.dashboard.recheck-days:3}") int recheckDays) {
        this.jdbc = jdbc; this.tx = new TransactionTemplate(txm); this.clock = clock; this.recheckDays = Math.max(1, recheckDays);
    }

    @Scheduled(fixedDelayString = "${amracare.dashboard.refresh-every:PT5M}", initialDelayString = "${amracare.dashboard.refresh-every:PT5M}")
    void run() {
        for (UUID tenant : jdbc.sql("SELECT tenant_id FROM dash_tenant ORDER BY refreshed_at NULLS FIRST").query(UUID.class).list()) {
            try { refresh(tenant, false); }
            catch (RuntimeException e) { log.warn("dashboard refresh failed for hospital {}", tenant, e); }
        }
    }

    /** Registers the hospital if new. Refreshes it; full = the whole history. Returns false if another server holds it. */
    boolean refresh(UUID tenant, boolean full) {
        jdbc.sql("INSERT INTO dash_tenant (tenant_id) VALUES (?) ON CONFLICT DO NOTHING").param(tenant).update();
        long started = System.nanoTime();
        Boolean done = tx.execute(s -> {
            TenantScope.apply(jdbc, tenant);
            if (!jdbc.sql("SELECT pg_try_advisory_xact_lock(hashtext('dashboard:' || ?))").param(tenant.toString()).query(Boolean.class).single())
                return false;
            Instant now = clock.instant();
            LocalDate today = new IstClock(clock).today();
            boolean never = jdbc.sql("SELECT refreshed_at IS NULL FROM dash_tenant WHERE tenant_id = ?").param(tenant).query(Boolean.class).single();
            LocalDate from = full || never ? firstDay(today) : today.minusDays(recheckDays - 1);
            days(from, today, now);
            doctors(from, today, now);
            standing(now);
            jdbc.sql("UPDATE dash_tenant SET refreshed_at = ?, refresh_ms = ? WHERE tenant_id = ?")
                .params(Timestamp.from(now), (int) Math.min(Integer.MAX_VALUE, (System.nanoTime() - started) / 1_000_000), tenant).update();
            return true;
        });
        return Boolean.TRUE.equals(done);
    }

    /** The hospital's first day with any activity (today if none). */
    private LocalDate firstDay(LocalDate today) {
        var first = jdbc.sql("""
                SELECT least(
                  (SELECT min((created_at AT TIME ZONE %1$s)::date) FROM patient),
                  (SELECT min(session_date) FROM queue_token),
                  (SELECT min((care_started_at AT TIME ZONE %1$s)::date) FROM encounter),
                  (SELECT min((finalised_at AT TIME ZONE %1$s)::date) FROM bill),
                  (SELECT min((decided_at AT TIME ZONE %1$s)::date) FROM bill_credit_note),
                  (SELECT min((paid_at AT TIME ZONE %1$s)::date) FROM payment),
                  (SELECT min((created_at AT TIME ZONE %1$s)::date) FROM refund))""".formatted(IST)).query(LocalDate.class).optional();
        LocalDate d = first.orElse(null);
        return d == null || d.isAfter(today) ? today : d;
    }

    /** Recomputes dash_day for every branch and day from..to (grouped sums over each source table). */
    private void days(LocalDate from, LocalDate to, Instant now) {
        jdbc.sql("""
                WITH w AS (SELECT CAST(:from AS date) AS d0, CAST(:to AS date) AS d1,
                                  (CAST(:from AS date)::timestamp AT TIME ZONE %1$s) AS t0, ((CAST(:to AS date) + 1)::timestamp AT TIME ZONE %1$s) AS t1),
                cal AS (SELECT f.id AS facility_id, g::date AS day FROM facility f, w, generate_series(w.d0, w.d1, interval '1 day') g),
                pat AS (SELECT registered_facility_id AS facility_id, (created_at AT TIME ZONE %1$s)::date AS day, count(*) AS n
                        FROM patient, w WHERE registered_facility_id IS NOT NULL AND created_at >= w.t0 AND created_at < w.t1 GROUP BY 1, 2),
                tok AS (SELECT facility_id, session_date AS day,
                               count(*) FILTER (WHERE status NOT IN ('CANCELLED', 'MOVED')) AS tokens,
                               count(*) FILTER (WHERE status = 'DONE') AS seen,
                               count(*) FILTER (WHERE status = 'NO_SHOW') AS no_show
                        FROM queue_token, w WHERE session_date BETWEEN w.d0 AND w.d1 GROUP BY 1, 2),
                enc AS (SELECT facility_id, (care_started_at AT TIME ZONE %1$s)::date AS day, count(*) AS n
                        FROM encounter, w WHERE care_started_at >= w.t0 AND care_started_at < w.t1 GROUP BY 1, 2),
                bil AS (SELECT facility_id, (finalised_at AT TIME ZONE %1$s)::date AS day, count(*) AS n, sum(payable_paise) AS paise
                        FROM bill, w WHERE finalised_at >= w.t0 AND finalised_at < w.t1 GROUP BY 1, 2),
                pha AS (SELECT b.facility_id, (b.finalised_at AT TIME ZONE %1$s)::date AS day, sum(l.amount_paise) AS paise
                        FROM bill_line l JOIN bill b ON b.id = l.bill_id, w
                        WHERE l.source = 'DISPENSE' AND NOT l.removed AND b.finalised_at >= w.t0 AND b.finalised_at < w.t1 GROUP BY 1, 2),
                crn AS (SELECT facility_id, (decided_at AT TIME ZONE %1$s)::date AS day,
                               sum(amount_paise) FILTER (WHERE kind = 'DISCOUNT') AS discount, sum(amount_paise) FILTER (WHERE kind = 'CANCEL') AS cancel
                        FROM bill_credit_note, w WHERE status = 'APPROVED' AND decided_at >= w.t0 AND decided_at < w.t1 GROUP BY 1, 2),
                pay AS (SELECT facility_id, (paid_at AT TIME ZONE %1$s)::date AS day,
                               sum(amount_paise) FILTER (WHERE method = 'CASH') AS cash, sum(amount_paise) FILTER (WHERE method = 'UPI') AS upi,
                               sum(amount_paise) FILTER (WHERE method = 'CARD') AS card
                        FROM payment, w WHERE status = 'PAID' AND paid_at >= w.t0 AND paid_at < w.t1 GROUP BY 1, 2),
                ref AS (SELECT facility_id, (created_at AT TIME ZONE %1$s)::date AS day, sum(amount_paise) AS paise
                        FROM refund, w WHERE created_at >= w.t0 AND created_at < w.t1 GROUP BY 1, 2)
                INSERT INTO dash_day (tenant_id, facility_id, day, new_patients, tokens, seen, no_show, consultations, bills, billed_paise, pharmacy_paise,
                                      discount_paise, cancelled_paise, cash_paise, upi_paise, card_paise, refunds_paise, refreshed_at)
                SELECT current_tenant(), cal.facility_id, cal.day, coalesce(pat.n, 0), coalesce(tok.tokens, 0), coalesce(tok.seen, 0), coalesce(tok.no_show, 0),
                       coalesce(enc.n, 0), coalesce(bil.n, 0), coalesce(bil.paise, 0), coalesce(pha.paise, 0), coalesce(crn.discount, 0), coalesce(crn.cancel, 0),
                       coalesce(pay.cash, 0), coalesce(pay.upi, 0), coalesce(pay.card, 0), coalesce(ref.paise, 0), :now
                FROM cal
                LEFT JOIN pat USING (facility_id, day) LEFT JOIN tok USING (facility_id, day) LEFT JOIN enc USING (facility_id, day)
                LEFT JOIN bil USING (facility_id, day) LEFT JOIN pha USING (facility_id, day) LEFT JOIN crn USING (facility_id, day)
                LEFT JOIN pay USING (facility_id, day) LEFT JOIN ref USING (facility_id, day)
                ON CONFLICT (tenant_id, facility_id, day) DO UPDATE SET
                    new_patients = EXCLUDED.new_patients, tokens = EXCLUDED.tokens, seen = EXCLUDED.seen, no_show = EXCLUDED.no_show,
                    consultations = EXCLUDED.consultations, bills = EXCLUDED.bills, billed_paise = EXCLUDED.billed_paise,
                    pharmacy_paise = EXCLUDED.pharmacy_paise, discount_paise = EXCLUDED.discount_paise, cancelled_paise = EXCLUDED.cancelled_paise,
                    cash_paise = EXCLUDED.cash_paise, upi_paise = EXCLUDED.upi_paise, card_paise = EXCLUDED.card_paise,
                    refunds_paise = EXCLUDED.refunds_paise, refreshed_at = EXCLUDED.refreshed_at""".formatted(IST))
            .param("from", from).param("to", to).param("now", Timestamp.from(now)).update();
    }

    /** Recomputes dash_doctor_day for from..to. A doctor and day with any token keeps its row (tokens are never deleted). */
    private void doctors(LocalDate from, LocalDate to, Instant now) {
        jdbc.sql("""
                INSERT INTO dash_doctor_day (tenant_id, facility_id, day, doctor_id, tokens, seen, no_show, refreshed_at)
                SELECT current_tenant(), facility_id, session_date, doctor_id,
                       count(*) FILTER (WHERE status NOT IN ('CANCELLED', 'MOVED')), count(*) FILTER (WHERE status = 'DONE'),
                       count(*) FILTER (WHERE status = 'NO_SHOW'), :now
                FROM queue_token WHERE session_date BETWEEN :from AND :to GROUP BY facility_id, session_date, doctor_id
                ON CONFLICT (tenant_id, facility_id, day, doctor_id) DO UPDATE SET
                    tokens = EXCLUDED.tokens, seen = EXCLUDED.seen, no_show = EXCLUDED.no_show, refreshed_at = EXCLUDED.refreshed_at""")
            .param("from", from).param("to", to).param("now", Timestamp.from(now)).update();
    }

    /** dash_now: dues on final bills (payable − approved credit notes − money allocated) and balances held, per branch. */
    private void standing(Instant now) {
        jdbc.sql("""
                WITH owed AS (
                    SELECT b.facility_id, b.payable_paise
                           - coalesce((SELECT sum(c.amount_paise) FROM bill_credit_note c WHERE c.bill_id = b.id AND c.status = 'APPROVED'), 0)
                           - coalesce((SELECT sum(a.amount_paise) FROM payment_allocation a WHERE a.bill_id = b.id), 0) AS paise
                    FROM bill b WHERE b.status = 'FINAL'),
                dues AS (SELECT facility_id, sum(paise) AS paise, count(*) AS n FROM owed WHERE paise > 0 GROUP BY 1),
                paid AS (SELECT facility_id, sum(amount_paise) AS paise FROM payment WHERE status = 'PAID' GROUP BY 1),
                used AS (SELECT facility_id, sum(amount_paise) AS paise FROM payment_allocation GROUP BY 1)
                INSERT INTO dash_now (tenant_id, facility_id, dues_paise, dues_bills, advances_paise, refreshed_at)
                SELECT current_tenant(), f.id, coalesce(dues.paise, 0), coalesce(dues.n, 0), coalesce(paid.paise, 0) - coalesce(used.paise, 0), :now
                FROM facility f LEFT JOIN dues ON dues.facility_id = f.id LEFT JOIN paid ON paid.facility_id = f.id LEFT JOIN used ON used.facility_id = f.id
                ON CONFLICT (tenant_id, facility_id) DO UPDATE SET
                    dues_paise = EXCLUDED.dues_paise, dues_bills = EXCLUDED.dues_bills, advances_paise = EXCLUDED.advances_paise, refreshed_at = EXCLUDED.refreshed_at""")
            .param("now", Timestamp.from(now)).update();
    }
}
