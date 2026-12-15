package in.amracare.messaging;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.events.IncompleteEventPublications;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Every minute, re-sends events whose listener or RabbitMQ send has not completed for over a minute
 * (for example RabbitMQ was down). Together with republish-on-restart this means an event is never lost.
 * With one app server this runs once; with several, add a lock (ShedLock) before scaling out.
 */
@Component
class OutboxRetryJob {
    private static final Logger log = LoggerFactory.getLogger(OutboxRetryJob.class);
    private final IncompleteEventPublications incomplete;

    OutboxRetryJob(IncompleteEventPublications incomplete) { this.incomplete = incomplete; }

    @Scheduled(fixedDelayString = "${amracare.messaging.outbox-retry:PT1M}", initialDelayString = "${amracare.messaging.outbox-retry:PT1M}")
    void retry() {
        try {
            incomplete.resubmitIncompletePublicationsOlderThan(Duration.ofMinutes(1));
        } catch (RuntimeException e) {
            log.warn("outbox retry failed, will try again: {}", e.getMessage());
        }
    }
}
