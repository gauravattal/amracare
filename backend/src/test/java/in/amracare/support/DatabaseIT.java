package in.amracare.support;

import org.testcontainers.DockerClientFactory;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Base for tests that need a real PostgreSQL 18 with the AmraCare roles.
 *
 * Where the database comes from:
 *   - AMRACARE_TEST_JDBC_URL set (e.g. jdbc:postgresql://localhost:5432/amracare): that database is used as is.
 *     It must already have infra/db-init.sql applied and should be fresh, because tests add fixed rows.
 *   - otherwise, if Docker is available: one PostgreSQL 18 container shared by every test class in the run.
 *   - otherwise the test class is skipped (each subclass has @EnabledIf("in.amracare.support.DatabaseIT#available")).
 *
 * RabbitMQ listeners and queue declaration are off in tests (src/test/resources/application.properties);
 * RabbitIT switches them on for messaging tests.
 */
public abstract class DatabaseIT {
    private static final String EXTERNAL = System.getenv("AMRACARE_TEST_JDBC_URL");
    private static PostgreSQLContainer container;

    public static boolean available() {
        if (EXTERNAL != null && !EXTERNAL.isBlank()) return true;
        try { return DockerClientFactory.instance().isDockerAvailable(); } catch (Throwable t) { return false; }
    }

    public static synchronized String jdbcUrl() {
        if (EXTERNAL != null && !EXTERNAL.isBlank()) return EXTERNAL;
        if (container == null) {
            // Each cached Spring test context keeps its own connection pool, so allow plenty of connections.
            container = new PostgreSQLContainer("postgres:18").withCommand("postgres", "-c", "max_connections=400")
                .withCopyFileToContainer(MountableFile.forHostPath("../infra/db-init.sql"), "/docker-entrypoint-initdb.d/01-init.sql");
            container.start();   // stopped by Testcontainers' cleanup when the JVM exits
        }
        return "jdbc:postgresql://" + container.getHost() + ":" + container.getMappedPort(5432) + "/amracare";
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", DatabaseIT::jdbcUrl);
        r.add("spring.datasource.username", () -> "amracare_app");
        r.add("spring.datasource.password", () -> "amracare");
        r.add("spring.datasource.hikari.maximum-pool-size", () -> "20");
        r.add("spring.datasource.hikari.minimum-idle", () -> "2");          // don't hold 20 idle connections per test context
        r.add("spring.flyway.url", DatabaseIT::jdbcUrl);
        r.add("spring.flyway.user", () -> "amracare_owner");
        r.add("spring.flyway.password", () -> "amracare");
        r.add("amracare.keycloak.admin.url", () -> "");                     // DEV-020: staff logins in memory (FakeStaffDirectory)
    }
}
