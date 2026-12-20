package in.amracare.billing;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;

/**
 * DEV-041 EC-37 "never": the backup when a webhook does not come. Every half minute it asks the gateway about UPI
 * orders still open (not paid, and not closed by the gateway) that are older than amracare.payments.poll-after
 * (1 minute) and were not checked in the last half minute, for up to two days. That includes payments stopped at the
 * counter, whose order may still be paid (EC-38: it then counts, and shows as to refund). Each order is checked in its
 * own transaction; answers only move payments forward.
 */
@Component
class PaymentStatusJob {
    private static final Logger log = LoggerFactory.getLogger(PaymentStatusJob.class);
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final Payments payments;
    private final PaymentGateway gateway;
    private final Clock clock;
    private final Duration pollAfter;

    PaymentStatusJob(JdbcClient jdbc, PlatformTransactionManager txm, Payments payments, PaymentGateway gateway, Clock clock, PaymentProperties props) {
        this.jdbc = jdbc; this.tx = new TransactionTemplate(txm); this.payments = payments; this.gateway = gateway; this.clock = clock;
        this.pollAfter = props.pollAfter() == null ? Duration.ofMinutes(1) : props.pollAfter();
    }

    @Scheduled(fixedDelayString = "${amracare.payments.check-every:PT30S}", initialDelayString = "${amracare.payments.check-every:PT30S}")
    void run() { checkWaiting(); }

    /** Returns how many waiting payments were asked about. */
    int checkWaiting() {
        var now = clock.instant();
        var refs = jdbc.sql("""
                SELECT tenant_id, payment_id, gateway_order_id FROM payment_ref WHERE open AND gateway = ? AND created_at < ? AND created_at > ? ORDER BY created_at LIMIT 200""")
            .params(gateway.name(), Timestamp.from(now.minus(pollAfter)), Timestamp.from(now.minus(Duration.ofDays(2))))
            .query((rs, n) -> new Object[]{rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3)}).list();
        int asked = 0;
        for (Object[] r : refs) {
            UUID tenant = (UUID) r[0], payment = (UUID) r[1];
            String order = (String) r[2];
            try {
                Boolean did = tx.execute(s -> {
                    in.amracare.tenancy.TenantScope.apply(jdbc, tenant);
                    boolean waiting = jdbc.sql("SELECT count(*) FROM payment WHERE id = ? AND status <> 'PAID' AND (checked_at IS NULL OR checked_at < ?)")
                        .params(payment, Timestamp.from(now.minusSeconds(30))).query(Long.class).single() > 0;
                    if (!waiting) return false;
                    payments.apply(tenant, payment, gateway.status(order), "poll");
                    return true;
                });
                if (Boolean.TRUE.equals(did)) asked++;
            } catch (RuntimeException e) {
                log.warn("payment status check failed for {}: {}", payment, e.toString());
            }
        }
        return asked;
    }
}
