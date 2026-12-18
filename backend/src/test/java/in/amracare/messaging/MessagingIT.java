package in.amracare.messaging;

import in.amracare.shared.Ids;
import in.amracare.support.RabbitIT;
import in.amracare.support.TestData;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.Externalized;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** DEV-010 done-when: a stopped consumer resumes without losing or repeating anything. Needs Docker (runs in CI). */
@EnabledIf("in.amracare.support.RabbitIT#available")
@SpringBootTest(properties = {
    "spring.rabbitmq.listener.simple.retry.initial-interval=100ms",
    "spring.rabbitmq.listener.simple.retry.max-attempts=3",
    "amracare.messaging.outbox-retry=PT2S"})
@Import(MessagingIT.Probe.class)
class MessagingIT extends RabbitIT {

    @Externalized("amracare.events::test.happened")
    public record TestHappened(UUID eventId, UUID tenantId, int n, boolean poison) implements IntegrationEvent {}

    static final Set<Integer> handled = ConcurrentHashMap.newKeySet();
    static final AtomicInteger duplicates = new AtomicInteger();
    static final AtomicBoolean poisonActive = new AtomicBoolean();

    static class TestConsumer {
        private final Inbox inbox;
        TestConsumer(Inbox inbox) { this.inbox = inbox; }

        @RabbitListener(queues = "amracare.test-consumer")
        @Transactional
        public void on(TestHappened e) {
            if (e.poison() && poisonActive.get()) throw new IllegalStateException("cannot handle event " + e.n());
            if (!inbox.firstTime("test-consumer", e.eventId())) { duplicates.incrementAndGet(); return; }
            handled.add(e.n());
        }
    }

    @TestConfiguration
    static class Probe {
        @Bean ConsumerQueue testConsumerQueue() { return new ConsumerQueue("test-consumer", "test.happened"); }
        @Bean TestConsumer testConsumer(Inbox inbox) { return new TestConsumer(inbox); }
    }

    @Autowired ApplicationEventPublisher events;
    @Autowired TransactionTemplate tx;
    @Autowired RabbitListenerEndpointRegistry listeners;
    @Autowired RabbitAdmin admin;
    @Autowired RabbitTemplate rabbit;
    @Autowired DeadLetters deadLetters;
    @Autowired JdbcClient jdbc;

    @BeforeEach void reset() {
        TestData.ensureSeeded();
        handled.clear(); duplicates.set(0); poisonActive.set(false);
        listeners.start();
    }

    TestHappened publish(int n, boolean poison) {
        var e = new TestHappened(Ids.newId(), TestData.TENANT_A, n, poison);
        tx.executeWithoutResult(s -> events.publishEvent(e));
        return e;
    }

    @Test void everyEventArrivesExactlyOnce() {
        IntStream.rangeClosed(1, 30).forEach(n -> publish(n, false));
        await().atMost(Duration.ofSeconds(30)).until(() -> handled.size() == 30);
        assertThat(handled).containsAll(IntStream.rangeClosed(1, 30).boxed().toList());
        await().atMost(Duration.ofSeconds(10)).until(() ->
            // only this test's events: other tests' events may wait for services this test does not run (e.g. Gotenberg)
            jdbc.sql("SELECT count(*) FROM event_publication WHERE completion_date IS NULL AND event_type LIKE '%TestHappened'").query(Long.class).single() == 0);
    }

    @Test void stoppedConsumerCatchesUpWithoutLossOrRepeats() {
        listeners.stop();
        IntStream.rangeClosed(101, 120).forEach(n -> publish(n, false));
        await().atMost(Duration.ofSeconds(20)).until(() -> admin.getQueueInfo("amracare.test-consumer").getMessageCount() == 20);
        assertThat(handled).isEmpty();
        listeners.start();
        await().atMost(Duration.ofSeconds(30)).until(() -> handled.size() == 20);
        assertThat(duplicates.get()).isZero();
    }

    @Test void aDuplicateDeliveryIsHandledOnce() {
        var e = new TestHappened(Ids.newId(), TestData.TENANT_A, 201, false);
        rabbit.convertAndSend("amracare.events", "test.happened", e);
        rabbit.convertAndSend("amracare.events", "test.happened", e);
        await().atMost(Duration.ofSeconds(20)).until(() -> handled.contains(201) && duplicates.get() == 1);
        assertThat(handled).containsExactly(201);
    }

    @Test void aFailingMessageGoesToDeadLettersAndCanBeReplayed() {
        poisonActive.set(true);
        publish(301, true);
        await().atMost(Duration.ofSeconds(30)).until(() -> deadLetters.counts().get("test-consumer") == 1);
        assertThat(handled).doesNotContain(301);
        poisonActive.set(false);                         // the bug is fixed
        assertThat(deadLetters.replay("test-consumer", 10)).isEqualTo(1);
        await().atMost(Duration.ofSeconds(20)).until(() -> handled.contains(301));
        assertThat(deadLetters.counts().get("test-consumer")).isZero();
    }
}
