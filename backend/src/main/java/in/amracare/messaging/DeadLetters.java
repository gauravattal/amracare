package in.amracare.messaging;

import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Looks at and replays dead-lettered messages. Replaying sends each message straight back to its consumer's
 * queue (default exchange, routing key = queue name), so other consumers of the same event are not disturbed.
 * The consumer's inbox still drops anything it has already handled.
 */
@Service
public class DeadLetters {
    private final RabbitTemplate rabbit;
    private final RabbitAdmin admin;
    private final Map<String, ConsumerQueue> consumers = new TreeMap<>();

    public DeadLetters(RabbitTemplate rabbit, RabbitAdmin admin, List<ConsumerQueue> consumers) {
        this.rabbit = rabbit;
        this.admin = admin;
        consumers.forEach(c -> this.consumers.put(c.name(), c));
    }

    /** Messages waiting in each consumer's dead-letter queue. */
    public Map<String, Long> counts() {
        Map<String, Long> out = new TreeMap<>();
        consumers.values().forEach(c -> {
            var info = admin.getQueueInfo(c.deadLetterQueue());
            out.put(c.name(), info == null ? 0L : info.getMessageCount());
        });
        return out;
    }

    /** Moves up to max messages from the consumer's dead-letter queue back to its queue; returns how many. */
    public int replay(String consumer, int max) {
        ConsumerQueue c = consumers.get(consumer);
        if (c == null) throw new in.amracare.shared.UserError("unknown-consumer", "There is no consumer called " + consumer + ".");
        int moved = 0;
        while (moved < max) {
            Message m = rabbit.receive(c.deadLetterQueue());
            if (m == null) break;
            m.getMessageProperties().getHeaders().remove("x-death");
            rabbit.send("", c.queue(), m);
            moved++;
        }
        return moved;
    }
}
