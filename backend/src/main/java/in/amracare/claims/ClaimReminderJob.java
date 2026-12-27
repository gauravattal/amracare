package in.amracare.claims;

import in.amracare.notification.NotificationRequest;
import in.amracare.notification.Notifications;
import in.amracare.shared.IstClock;
import in.amracare.shared.Lang;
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
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.UUID;

/**
 * DEV-073 EC-47: a reminder before a query's deadline. Every hour, for each hospital with claims: each open query due
 * within the hospital's reminder days (or already late) sends one message to the hospital's reminder mobile; the
 * notification's dedup key ({@code claim-query-due:<query>}) keeps it to one per query. Without a reminder mobile the
 * claims screen's list of queries due is the reminder. The message names no patient.
 */
@Component
class ClaimReminderJob {
    private static final Logger log = LoggerFactory.getLogger(ClaimReminderJob.class);
    static final String JOB = "claims.query_reminders";
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd-MM-yyyy");
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final ClaimTracker tracker;
    private final Notifications notifications;
    private final Clock clock;

    ClaimReminderJob(JdbcClient jdbc, PlatformTransactionManager txm, ClaimTracker tracker, Notifications notifications, Clock clock) {
        this.jdbc = jdbc; this.tx = new TransactionTemplate(txm); this.tracker = tracker; this.notifications = notifications; this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${amracare.claims.reminder-every:PT1H}", initialDelayString = "${amracare.claims.reminder-every:PT1H}")
    void run() {
        for (UUID tenant : jdbc.sql("SELECT tenant_id FROM claim_tenant ORDER BY checked_at NULLS FIRST").query(UUID.class).list()) {
            try { runFor(tenant); }
            catch (RuntimeException e) { log.warn("claim reminders failed for hospital {}", tenant, e); }
        }
    }

    /** Sends what is due for one hospital. Returns how many reminders were asked for (repeats are dropped by the dedup key). */
    int runFor(UUID tenant) {
        Integer n = tx.execute(s -> {
            TenantScope.apply(jdbc, tenant);
            jdbc.sql("UPDATE claim_tenant SET checked_at = ? WHERE tenant_id = ?").params(Timestamp.from(clock.instant()), tenant).update();
            var set = tracker.readSetting();
            if (set.reminderPhone() == null) return 0;
            LocalDate today = new IstClock(clock).today();
            String hospital = jdbc.sql("SELECT name FROM tenant WHERE id = ?").param(tenant).query(String.class).single();
            int sent = 0;
            for (var q : tracker.openQueries(null, today)) {
                if (q.daysLeft() > set.remindDays()) continue;
                notifications.send(new NotificationRequest(tenant, null, set.reminderPhone(), Lang.of(set.reminderLang()), "claims.query_due", Map.of(
                    "hospital", hospital, "payer", q.payerName(), "claim", q.claimNumber() == null ? "-" : q.claimNumber(),
                    "due", q.dueOn().format(DAY)), "claim-query-due:" + q.queryId()));
                sent++;
            }
            return sent;
        });
        return n == null ? 0 : n;
    }
}
