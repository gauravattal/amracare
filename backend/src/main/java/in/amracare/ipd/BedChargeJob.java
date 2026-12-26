package in.amracare.ipd;

import in.amracare.tenancy.TenantScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

/**
 * DEV-056: every amracare.ipd.bed-charge-every (15 minutes) posts the bed days begun since the last run for every
 * patient still admitted, in every hospital in ipd_tenant (handbook 9ap). Each admission in its own transaction,
 * inside its hospital's tenant scope; an advisory lock per admission means two servers never post the same stay,
 * and posting twice writes nothing (a day posted stays posted unless its bed changes). DEV-057: each run also
 * checks the stay's deposit against the branch's low-deposit level.
 */
@Component
class BedChargeJob {
    private static final Logger log = LoggerFactory.getLogger(BedChargeJob.class);
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final BedCharges charges;
    private final RunningBills bills;
    private final Clock clock;

    BedChargeJob(JdbcClient jdbc, PlatformTransactionManager txm, BedCharges charges, RunningBills bills, Clock clock) {
        this.jdbc = jdbc; this.tx = new TransactionTemplate(txm); this.charges = charges; this.bills = bills; this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${amracare.ipd.bed-charge-every:PT15M}", initialDelayString = "${amracare.ipd.bed-charge-every:PT15M}")
    void run() {
        for (UUID tenant : jdbc.sql("SELECT tenant_id FROM ipd_tenant ORDER BY charged_at NULLS FIRST").query(UUID.class).list()) {
            try { runFor(tenant); }
            catch (RuntimeException e) { log.warn("bed charges failed for hospital {}", tenant, e); }
        }
    }

    /** Posts for every open admission of the hospital. Returns the lines written. */
    int runFor(UUID tenant) {
        Instant now = clock.instant();
        var open = tx.execute(s -> {
            TenantScope.apply(jdbc, tenant);
            return jdbc.sql("SELECT id FROM admission WHERE status = 'ADMITTED' ORDER BY admitted_at").query(UUID.class).list();
        });
        int lines = 0;
        for (UUID admission : open) {
            try {
                Integer n = tx.execute(s -> {
                    TenantScope.apply(jdbc, tenant);
                    if (!jdbc.sql("SELECT pg_try_advisory_xact_lock(hashtext('bed-charges:' || ?))").param(admission.toString()).query(Boolean.class).single()) return 0;
                    String status = jdbc.sql("SELECT status FROM admission WHERE id = ?").param(admission).query(String.class).single();
                    if (!"ADMITTED".equals(status)) return 0;   // discharged since the list was read
                    int written = charges.post(tenant, admission, now, "system:" + BedCharges.JOB, BedCharges.JOB_NAME);
                    bills.check(tenant, admission);   // DEV-057: a drop below the deposit level, or a deposit that brought it back
                    return written;
                });
                lines += n == null ? 0 : n;
            } catch (RuntimeException e) {
                log.warn("bed charges failed for admission {}", admission, e);
            }
        }
        tx.executeWithoutResult(s -> jdbc.sql("UPDATE ipd_tenant SET charged_at = ? WHERE tenant_id = ?").params(Timestamp.from(now), tenant).update());
        return lines;
    }
}
