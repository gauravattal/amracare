package in.amracare.opd;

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
import java.util.List;
import java.util.UUID;

/**
 * EC-15: every few seconds (amracare.opd.offer-sweep), finds waitlist offers that ran out in any hospital, using
 * waitlist_offer_timer (ids and times only), and for each hospital ends them and offers the slot to the next patient
 * (Appointments.sweepInScope), each hospital in its own transaction and scope. Every appointment operation does the
 * same for its own hospital first, so the desk never sees a stale offer even between runs.
 * With one app server this runs once; with several, add a lock (ShedLock) before scaling out (as OutboxRetryJob).
 */
@Component
class OfferTimer {
    private static final Logger log = LoggerFactory.getLogger(OfferTimer.class);
    private final JdbcClient jdbc;
    private final Appointments appointments;
    private final TransactionTemplate tx;
    private final Clock clock;

    OfferTimer(JdbcClient jdbc, Appointments appointments, PlatformTransactionManager txManager, Clock clock) {
        this.jdbc = jdbc; this.appointments = appointments; this.tx = new TransactionTemplate(txManager); this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${amracare.opd.offer-sweep:PT30S}", initialDelayString = "${amracare.opd.offer-sweep:PT30S}")
    public void sweep() {
        List<UUID> tenants = jdbc.sql("SELECT DISTINCT tenant_id FROM waitlist_offer_timer WHERE NOT done AND expires_at <= ?")
            .param(Timestamp.from(clock.instant())).query(UUID.class).list();
        for (UUID tenant : tenants) {
            try {
                tx.executeWithoutResult(st -> {
                    TenantScope.apply(jdbc, tenant);
                    appointments.sweepInScope(tenant);
                });
            } catch (RuntimeException e) {
                log.warn("offer sweep failed for hospital {}: {}", tenant, e.toString());
            }
        }
    }
}
