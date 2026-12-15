package in.amracare;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Starts the whole application on a real PostgreSQL 18 and checks the migrations ran.
 * Needs Docker: runs in CI, skipped on machines without it.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AppStartupIT {
    @Container
    static PostgreSQLContainer pg = new PostgreSQLContainer("postgres:18")
        .withCopyFileToContainer(MountableFile.forHostPath("../infra/db-init.sql"), "/docker-entrypoint-initdb.d/01-init.sql");

    @DynamicPropertySource
    static void db(DynamicPropertyRegistry r) {
        String url = "jdbc:postgresql://" + pg.getHost() + ":" + pg.getMappedPort(5432) + "/amracare";
        r.add("spring.datasource.url", () -> url);
        r.add("spring.datasource.username", () -> "amracare_app");
        r.add("spring.datasource.password", () -> "amracare");
        r.add("spring.flyway.url", () -> url);
        r.add("spring.flyway.user", () -> "amracare_owner");
        r.add("spring.flyway.password", () -> "amracare");
    }

    @Autowired JdbcClient jdbc;

    @Test void startsAndMigrates() {
        // The app role sees only tables it was granted, so this also checks the grants.
        Integer tables = jdbc.sql("SELECT count(*) FROM information_schema.tables WHERE table_name IN ('patient', 'audit_event', 'access_log')")
            .query(Integer.class).single();
        assertThat(tables).isEqualTo(3);
    }
}
