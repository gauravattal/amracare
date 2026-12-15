package in.amracare.messaging;

import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.support.converter.JacksonJsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.util.ArrayList;
import java.util.List;

/**
 * Exchanges:
 *   amracare.events  (topic)  every @Externalized event, routing key = event name, e.g. "bill.paid"
 *   amracare.dlx     (direct) dead letters, routing key = the queue they came from
 * Queues come from ConsumerQueue beans. Declaration is skipped when amracare.messaging.declare=false (tests
 * without RabbitMQ). Messages are JSON (Jackson 3).
 */
@Configuration
@EnableScheduling
class MessagingConfig {
    static final String EVENTS = "amracare.events";
    static final String DEAD_LETTERS = "amracare.dlx";

    @Bean MessageConverter jsonMessages() { return new JacksonJsonMessageConverter(); }

    @Bean TopicExchange eventsExchange() { return new TopicExchange(EVENTS, true, false); }
    @Bean DirectExchange deadLetterExchange() { return new DirectExchange(DEAD_LETTERS, true, false); }

    @Bean
    @ConditionalOnProperty(name = "amracare.messaging.declare", havingValue = "true", matchIfMissing = true)
    Declarables consumerQueues(List<ConsumerQueue> consumers, TopicExchange events, DirectExchange deadLetters) {
        List<Declarable> all = new ArrayList<>();
        for (ConsumerQueue c : consumers) all.addAll(c.declarables(events, deadLetters).getDeclarables());
        return new Declarables(all);
    }

    @Bean RabbitAdmin rabbitAdmin(ConnectionFactory cf,
                                  @org.springframework.beans.factory.annotation.Value("${amracare.messaging.declare:true}") boolean declare) {
        RabbitAdmin admin = new RabbitAdmin(cf);
        admin.setAutoStartup(declare);
        return admin;
    }
}
