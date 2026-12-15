package in.amracare.support;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.rabbitmq.RabbitMQContainer;

/**
 * Base for tests that need RabbitMQ as well as PostgreSQL. RabbitMQ comes from AMRACARE_TEST_RABBIT_HOST
 * (port 5672, guest/guest) or a shared rabbitmq:4 container; without either, subclasses are skipped
 * (@EnabledIf("in.amracare.support.RabbitIT#available")). Listeners and queue declaration are switched on.
 */
public abstract class RabbitIT extends DatabaseIT {
    private static final String EXTERNAL = System.getenv("AMRACARE_TEST_RABBIT_HOST");
    private static RabbitMQContainer container;

    public static boolean available() {
        if (!DatabaseIT.available()) return false;
        if (EXTERNAL != null && !EXTERNAL.isBlank()) return true;
        try { return DockerClientFactory.instance().isDockerAvailable(); } catch (Throwable t) { return false; }
    }

    static synchronized RabbitMQContainer container() {
        if (container == null) { container = new RabbitMQContainer("rabbitmq:4-management"); container.start(); }
        return container;
    }

    @DynamicPropertySource
    static void rabbit(DynamicPropertyRegistry r) {
        boolean ext = EXTERNAL != null && !EXTERNAL.isBlank();
        r.add("spring.rabbitmq.host", () -> ext ? EXTERNAL : container().getHost());
        r.add("spring.rabbitmq.port", () -> ext ? 5672 : container().getAmqpPort());
        r.add("spring.rabbitmq.username", () -> ext ? "guest" : container().getAdminUsername());
        r.add("spring.rabbitmq.password", () -> ext ? "guest" : container().getAdminPassword());
        r.add("spring.rabbitmq.listener.simple.auto-startup", () -> "true");
        r.add("amracare.messaging.declare", () -> "true");
    }
}
