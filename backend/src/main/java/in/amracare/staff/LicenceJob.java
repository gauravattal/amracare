package in.amracare.staff;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;

/** DEV-080 (EC-55): every `amracare.staff.licence-check-every` (PT1H), reminders and role holds for each hospital with licences. */
@Component
class LicenceJob {
    private static final Logger log = LoggerFactory.getLogger(LicenceJob.class);
    private final JdbcClient jdbc;
    private final Licences licences;
    private final TransactionTemplate tx;

    LicenceJob(JdbcClient jdbc, Licences licences, PlatformTransactionManager txm) { this.jdbc = jdbc; this.licences = licences; this.tx = new TransactionTemplate(txm); }

    @Scheduled(fixedDelayString = "${amracare.staff.licence-check-every:PT1H}", initialDelayString = "${amracare.staff.licence-check-every:PT1H}")
    void run() {
        for (UUID tenant : jdbc.sql("SELECT tenant_id FROM licence_tenant ORDER BY checked_at NULLS FIRST").query(UUID.class).list()) {
            try { runFor(tenant); }
            catch (RuntimeException e) { log.warn("licence check failed for hospital {}", tenant, e); }
        }
    }

    int runFor(UUID tenant) { return tx.execute(s -> licences.check(tenant)); }
}
