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
        // DEV-022 columns: everyone has a sex and a birth date; some ages are estimates; children's phone is a parent's;
        // unknown patients have temporary numbers; both branches have both number series.
        assertThat(inDemo(() -> jdbc.sql("SELECT count(*) FROM patient WHERE sex IS NULL OR birth_date IS NULL").query(Integer.class).single())).isZero();
        assertThat(this.<Integer>inDemo(() -> jdbc.sql("SELECT count(*) FROM patient WHERE birth_date_estimated AND NOT unknown").query(Integer.class).single())).isPositive();
        assertThat(this.<Integer>inDemo(() -> jdbc.sql("SELECT count(*) FROM patient WHERE phone_relation = 'PARENT'").query(Integer.class).single())).isPositive();
        assertThat(inDemo(() -> jdbc.sql("SELECT count(*) FROM patient WHERE unknown AND mrn NOT LIKE 'TMP1/%'").query(Integer.class).single())).isZero();
        assertThat(inDemo(() -> jdbc.sql("SELECT count(*) FROM patient WHERE phone IS NOT NULL AND phone_relation IS NULL").query(Integer.class).single())).isZero();
        assertThat(inDemo(() -> jdbc.sql("SELECT count(*) FROM number_series_config").query(Integer.class).single())).isEqualTo(4);
        // DEV-023: every child with a phone has a consented guardian link to the adult who owns the number.
        assertThat(inDemo(() -> jdbc.sql("""
            SELECT count(*) FROM patient c WHERE c.phone IS NOT NULL AND NOT c.unknown
               AND c.birth_date > current_date - interval '18 years'
               AND NOT EXISTS (SELECT 1 FROM patient_link l WHERE l.patient_id = c.id AND l.guardian AND l.consent_method IS NOT NULL)
               AND EXISTS (SELECT 1 FROM patient g WHERE g.phone = c.phone AND g.phone_relation = 'SELF'
                             AND g.birth_date <= current_date - interval '18 years')""").query(Integer.class).single())).isZero();
        assertThat(this.<Integer>inDemo(() -> jdbc.sql("SELECT count(*) FROM patient_link WHERE guardian").query(Integer.class).single())).isPositive();
        // DEV-031: the starter medicine list, once.
        assertThat(inDemo(() -> jdbc.sql("SELECT count(*) FROM drug").query(Integer.class).single())).isEqualTo(41);
        assertThat(inDemo(() -> jdbc.sql("SELECT count(*) FROM lab_test").query(Integer.class).single())).isEqualTo(32);   // DEV-033
        assertThat(inDemo(() -> jdbc.sql("SELECT count(*) FROM stock_item").query(Integer.class).single())).isEqualTo(41);   // DEV-034
        assertThat(inDemo(() -> jdbc.sql("SELECT count(*) FROM stock_location").query(Integer.class).single())).isEqualTo(4);
        assertThat(inDemo(() -> jdbc.sql("SELECT count(*) FROM supplier").query(Integer.class).single())).isEqualTo(2);
        assertThat(inDemo(() -> jdbc.sql("SELECT count(*) FROM charge_item").query(Integer.class).single())).isEqualTo(10);
        // DEV-025: the demo doctors, their timetable at both branches and one leave.
        assertThat(inDemo(() -> jdbc.sql("SELECT count(*) FROM doctor").query(Integer.class).single())).isEqualTo(DemoHospital.DOCTORS.size());
        assertThat(inDemo(() -> jdbc.sql("SELECT count(DISTINCT facility_id) FROM schedule_rule").query(Integer.class).single())).isEqualTo(2);
        assertThat(inDemo(() -> jdbc.sql("SELECT count(*) FROM schedule_exception WHERE kind = 'LEAVE'").query(Integer.class).single())).isEqualTo(1);
        // DEV-026: demo appointments in the next days.
        assertThat(this.<Integer>inDemo(() -> jdbc.sql("SELECT count(*) FROM appointment").query(Integer.class).single())).isPositive();
        // Row-level security still holds: another hospital sees none of them.
        Integer seenByOther = new TransactionTemplate(txm).execute(s -> {
            TenantScope.apply(jdbc, in.amracare.support.TestData.TENANT_A);
            return jdbc.sql("SELECT count(*) FROM patient WHERE tenant_id = ?").param(DemoHospital.TENANT).query(Integer.class).single();
        });
        assertThat(seenByOther).isZero();
    }

    @Test void refusesWhenRealMessagingIsConfigured() {
        var env = new org.springframework.mock.env.MockEnvironment().withProperty("amracare.notifications.whatsapp.provider", "meta");
        var s = new Seeder(jdbc, txm, null, null, null, null, null, new SeedProperties(true, false, 1, 1L, null, null, null), env, null, null);
        assertThatThrownBy(s::refuseUnlessMessagesAreFake).hasMessageContaining("must both be 'fake'");
    }
}
