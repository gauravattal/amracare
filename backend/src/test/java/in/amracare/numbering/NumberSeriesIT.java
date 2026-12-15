package in.amracare.numbering;

import in.amracare.shared.UserError;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.*;

/** DEV-009 done-when: 100 parallel requests yield 100 unique consecutive numbers. Needs Docker (runs in CI). */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
class NumberSeriesIT {
    @Container
    static PostgreSQLContainer pg = new PostgreSQLContainer("postgres:18")
        .withCopyFileToContainer(MountableFile.forHostPath("../infra/db-init.sql"), "/docker-entrypoint-initdb.d/01-init.sql");

    static String url() { return "jdbc:postgresql://" + pg.getHost() + ":" + pg.getMappedPort(5432) + "/amracare"; }

    @DynamicPropertySource
    static void db(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", NumberSeriesIT::url);
        r.add("spring.datasource.username", () -> "amracare_app");
        r.add("spring.datasource.password", () -> "amracare");
        r.add("spring.datasource.hikari.maximum-pool-size", () -> "20");
        r.add("spring.flyway.url", NumberSeriesIT::url);
        r.add("spring.flyway.user", () -> "amracare_owner");
        r.add("spring.flyway.password", () -> "amracare");
    }

    static final UUID A = UUID.fromString("0193b7a0-0000-7000-8000-00000000000a"), B = UUID.fromString("0193b7a0-0000-7000-8000-00000000000b");
    static final UUID FA = UUID.fromString("0193b7a0-0000-7000-8000-0000000000f1"), FB = UUID.fromString("0193b7a0-0000-7000-8000-0000000000f2");
    static final LocalDate DEC_2026 = LocalDate.of(2026, 12, 15);

    @Autowired NumberSeries numbers;
    @Autowired TransactionTemplate tx;

    /** Two hospitals with one branch each, inserted as the owner (new tenants need FORCE RLS off briefly). */
    static boolean seeded;
    @Autowired void seed(org.springframework.boot.flyway.autoconfigure.FlywayMigrationInitializer migrated) {
        if (seeded) return;
        var owner = JdbcClient.create(new DriverManagerDataSource(url(), "amracare_owner", "amracare"));
        owner.sql("ALTER TABLE tenant NO FORCE ROW LEVEL SECURITY").update();
        owner.sql("INSERT INTO tenant (id, name) VALUES (?, 'Hospital A'), (?, 'Clinic B')").params(A, B).update();
        owner.sql("ALTER TABLE tenant FORCE ROW LEVEL SECURITY").update();
        owner.sql("ALTER TABLE facility NO FORCE ROW LEVEL SECURITY").update();
        owner.sql("INSERT INTO facility (id, tenant_id, name) VALUES (?, ?, 'Main'), (?, ?, 'Main')").params(FA, A, FB, B).update();
        owner.sql("ALTER TABLE facility FORCE ROW LEVEL SECURITY").update();
        seeded = true;
    }

    DocumentNumber next(UUID t, UUID f, String series, LocalDate d) {
        return tx.execute(s -> numbers.next(t, f, series, d));
    }

    @Test void hundredParallelBillsGetHundredConsecutiveNumbers() throws Exception {
        numbers.configure(A, FA, "bill", "AMR1");
        ExecutorService pool = Executors.newFixedThreadPool(16);
        List<Future<DocumentNumber>> fs = new ArrayList<>();
        CountDownLatch go = new CountDownLatch(1);
        for (int i = 0; i < 100; i++) fs.add(pool.submit(() -> { go.await(); return next(A, FA, "bill", DEC_2026); }));
        go.countDown();
        Set<Long> got = new TreeSet<>();
        for (var f : fs) {
            DocumentNumber n = f.get(60, TimeUnit.SECONDS);
            assertThat(n.prefix()).isEqualTo("AMR1");
            got.add(n.sequence());
        }
        pool.shutdown();
        assertThat(got).containsExactlyElementsOf(LongStream.rangeClosed(1, 100).boxed().toList());
        assertThat(next(A, FA, "bill", DEC_2026)).hasToString("AMR1/2627/000101");
    }

    @Test void aRolledBackBillGivesItsNumberBack() {
        numbers.configure(A, FA, "receipt", "RC1");
        assertThat(next(A, FA, "receipt", DEC_2026).sequence()).isEqualTo(1);
        tx.executeWithoutResult(s -> { numbers.next(A, FA, "receipt", DEC_2026); s.setRollbackOnly(); });
        assertThat(next(A, FA, "receipt", DEC_2026).sequence()).isEqualTo(2);
    }

    @Test void newFinancialYearStartsAgainAtOne() {
        numbers.configure(A, FA, "refund", "RF1");
        assertThat(next(A, FA, "refund", LocalDate.of(2027, 3, 31))).hasToString("RF1/2627/000001");
        assertThat(next(A, FA, "refund", LocalDate.of(2027, 3, 31))).hasToString("RF1/2627/000002");
        assertThat(next(A, FA, "refund", LocalDate.of(2027, 4, 1))).hasToString("RF1/2728/000001");
    }

    @Test void offlineCounterHasItsOwnSeries() {
        numbers.configure(A, FA, "bill:C1", "AC1");
        assertThat(next(A, FA, "bill:C1", DEC_2026)).hasToString("AC1/2627/000001");
    }

    // Tests share one database, so each uses series names no other test uses.
    @Test void rulesAreEnforced() {
        numbers.configure(A, FA, "admission", "ADM");
        assertThatThrownBy(() -> numbers.configure(A, FA, "lab-report", "ADM"))
            .isInstanceOfSatisfying(UserError.class, e -> assertThat(e.code()).isEqualTo("prefix-in-use"));
        assertThatThrownBy(() -> numbers.configure(A, FA, "admission", "AD2"))
            .isInstanceOfSatisfying(UserError.class, e -> assertThat(e.code()).isEqualTo("series-exists"));
        assertThatThrownBy(() -> numbers.configure(A, FA, "Bill", "X"))
            .isInstanceOfSatisfying(UserError.class, e -> assertThat(e.code()).isEqualTo("bad-series-name"));
        assertThatThrownBy(() -> next(A, FA, "payslip", DEC_2026))
            .isInstanceOfSatisfying(UserError.class, e -> assertThat(e.code()).isEqualTo("series-not-set-up"));
        assertThatThrownBy(() -> numbers.next(A, FA, "admission", DEC_2026))          // outside a transaction
            .isInstanceOf(org.springframework.transaction.IllegalTransactionStateException.class);
    }

    @Test void anotherHospitalCannotUseThisHospitalsSeries() {
        numbers.configure(A, FA, "claim", "CL1");
        // Clinic B asking for Hospital A's branch sees no configuration, because row-level security hides it.
        assertThatThrownBy(() -> next(B, FA, "claim", DEC_2026))
            .isInstanceOfSatisfying(UserError.class, e -> assertThat(e.code()).isEqualTo("series-not-set-up"));
    }
}
