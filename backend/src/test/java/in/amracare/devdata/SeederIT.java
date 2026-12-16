package in.amracare.devdata;

import in.amracare.support.DatabaseIT;
import in.amracare.tenancy.TenantScope;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The seed against a real database (no Keycloak): hospital, branches, MRN series, patients; a second run adds nothing. */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest
@TestPropertySource(properties = {"amracare.seed.enabled=true", "amracare.seed.patients=300", "amracare.seed.random-seed=42", "amracare.seed.keycloak.url="})
class SeederIT extends DatabaseIT {
    @Autowired Seeder seeder;
    @Autowired JdbcClient jdbc;
    @Autowired PlatformTransactionManager txm;

    <T> T inDemo(java.util.function.Supplier<T> q) {
        return new TransactionTemplate(txm).execute(s -> { TenantScope.apply(jdbc, DemoHospital.TENANT); return q.get(); });
    }

    @Test void seedsTheDemoHospitalOnceAndOnlyOnce() {
        Seeder.Summary first = seeder.seed();
        Seeder.Summary second = seeder.seed();
        assertThat(second.patientsAdded()).isZero();
        assertThat(second.tenantCreated()).isFalse();
        assertThat(first.patientsBefore() + first.patientsAdded()).isEqualTo(300);

        assertThat(inDemo(() -> jdbc.sql("SELECT count(*) FROM patient").query(Integer.class).single())).isEqualTo(300);
        assertThat(inDemo(() -> jdbc.sql("SELECT name FROM facility ORDER BY name").query(String.class).list()))
            .containsExactly("Badnera clinic", "Main hospital, Rajapeth");
        assertThat(inDemo(() -> jdbc.sql("SELECT count(DISTINCT mrn) FROM patient").query(Integer.class).single())).isEqualTo(300);
        assertThat(inDemo(() -> jdbc.sql("SELECT min(mrn) FROM patient").query(String.class).single())).matches("SSH1/[0-9-]+/000001");
        assertThat(this.<Integer>inDemo(() -> jdbc.sql("SELECT count(*) FROM patient WHERE full_name ~ '[ऀ-ॿ]'").query(Integer.class).single())).isPositive();
        // Row-level security still holds: another hospital sees none of them.
        Integer seenByOther = new TransactionTemplate(txm).execute(s -> {
            TenantScope.apply(jdbc, in.amracare.support.TestData.TENANT_A);
            return jdbc.sql("SELECT count(*) FROM patient WHERE tenant_id = ?").param(DemoHospital.TENANT).query(Integer.class).single();
        });
        assertThat(seenByOther).isZero();
    }

    @Test void refusesWhenRealMessagingIsConfigured() {
        var env = new org.springframework.mock.env.MockEnvironment().withProperty("amracare.notifications.whatsapp.provider", "meta");
        var s = new Seeder(jdbc, txm, null, new SeedProperties(true, false, 1, 1L, null, null, null), env, null, null);
        assertThatThrownBy(s::refuseUnlessMessagesAreFake).hasMessageContaining("must both be 'fake'");
    }
}
