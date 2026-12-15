package in.amracare.messaging;

import org.springframework.amqp.core.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * One consumer's queue, its bindings and its dead-letter queue. A module that consumes events declares a bean:
 *
 *   @Bean ConsumerQueue stockOnBillPaid() { return new ConsumerQueue("pharmacy-stock", "bill.paid", "bill.cancelled"); }
 *
 * and listens with @RabbitListener(queues = "amracare.pharmacy-stock"). Names: queue "amracare.<name>",
 * dead letters "amracare.<name>.dlq". A message that still fails after the retries (application.yaml,
 * spring.rabbitmq.listener.simple.retry) is moved to the dead-letter queue, from where it can be replayed.
 */
public record ConsumerQueue(String name, List<String> routingKeys) {
    public ConsumerQueue(String name, String... routingKeys) { this(name, List.of(routingKeys)); }

    public ConsumerQueue {
        if (name == null || !name.matches("[a-z][a-z0-9-]{1,40}")) throw new IllegalArgumentException("consumer name: " + name);
        if (routingKeys == null || routingKeys.isEmpty()) throw new IllegalArgumentException("at least one routing key");
        routingKeys = List.copyOf(routingKeys);
    }

    public String queue() { return "amracare." + name; }
    public String deadLetterQueue() { return queue() + ".dlq"; }

    Declarables declarables(TopicExchange events, DirectExchange deadLetters) {
        List<Declarable> d = new ArrayList<>();
        Queue q = new Queue(queue(), true, false, false, Map.of(
            "x-dead-letter-exchange", deadLetters.getName(),
            "x-dead-letter-routing-key", queue()));
        Queue dlq = new Queue(deadLetterQueue(), true);
        d.add(q);
        d.add(dlq);
        for (String key : routingKeys) d.add(BindingBuilder.bind(q).to(events).with(key));
        d.add(BindingBuilder.bind(dlq).to(deadLetters).with(queue()));
        return new Declarables(d);
    }
}
