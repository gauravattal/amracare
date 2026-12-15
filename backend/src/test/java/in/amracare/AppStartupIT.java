package in.amracare;

import in.amracare.support.DatabaseIT;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;

import static org.assertj.core.api.Assertions.assertThat;

/** Starts the whole application on a real PostgreSQL 18 and checks the migrations and grants. */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AppStartupIT extends DatabaseIT {
    @Autowired JdbcClient jdbc;

    @Test void startsAndMigrates() {
        // The app role sees only tables it was granted, so this also checks the grants.
        Integer tables = jdbc.sql("""
                SELECT count(*) FROM information_schema.tables
                WHERE table_name IN ('patient', 'audit_event', 'access_log', 'number_series', 'idempotency_key', 'event_publication')""")
            .query(Integer.class).single();
        assertThat(tables).isEqualTo(6);
    }
}
