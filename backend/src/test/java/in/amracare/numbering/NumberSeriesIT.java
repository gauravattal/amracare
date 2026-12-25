package in.amracare.numbering;

import in.amracare.shared.UserError;
import in.amracare.support.DatabaseIT;
import in.amracare.support.TestData;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.*;

/** DEV-009 done-when: 100 parallel requests yield 100 unique consecutive numbers. Needs Docker (runs in CI). */
@EnabledIf("in.amracare.support.DatabaseIT#available")
@SpringBootTest
class NumberSeriesIT extends DatabaseIT {
    static final UUID A = TestData.TENANT_A, B = TestData.TENANT_B, FA = TestData.FACILITY_A;
    static final LocalDate DEC_2026 = LocalDate.of(2026, 12, 15);

    @Autowired NumberSeries numbers;
    @Autowired TransactionTemplate tx;

    @BeforeEach void seed() { TestData.ensureSeeded(); }

    DocumentNumber next(UUID t, UUID f, String series, LocalDate d) {
        return tx.execute(s -> numbers.next(t, f, series, d));
    }

    @Test void hundredParallelBillsGetHundredConsecutiveNumbers() throws Exception {
        numbers.configure(A, FA, "invoice", "AMR1");
        ExecutorService pool = Executors.newFixedThreadPool(16);
        List<Future<DocumentNumber>> fs = new ArrayList<>();
        CountDownLatch go = new CountDownLatch(1);
        for (int i = 0; i < 100; i++) fs.add(pool.submit(() -> { go.await(); return next(A, FA, "invoice", DEC_2026); }));
        go.countDown();
        Set<Long> got = new TreeSet<>();
        for (var f : fs) {
            DocumentNumber n = f.get(60, TimeUnit.SECONDS);
            assertThat(n.prefix()).isEqualTo("AMR1");
            got.add(n.sequence());
        }
        pool.shutdown();
        assertThat(got).containsExactlyElementsOf(LongStream.rangeClosed(1, 100).boxed().toList());
        assertThat(next(A, FA, "invoice", DEC_2026)).hasToString("AMR1/2627/000101");
    }

    @Test void aRolledBackBillGivesItsNumberBack() {
        numbers.configure(A, FA, "token-slip", "TS1");
        assertThat(next(A, FA, "token-slip", DEC_2026).sequence()).isEqualTo(1);
        tx.executeWithoutResult(s -> { numbers.next(A, FA, "token-slip", DEC_2026); s.setRollbackOnly(); });
        assertThat(next(A, FA, "token-slip", DEC_2026).sequence()).isEqualTo(2);
    }

    @Test void newFinancialYearStartsAgainAtOne() {
        numbers.configure(A, FA, "voucher", "VC1");
        assertThat(next(A, FA, "voucher", LocalDate.of(2027, 3, 31))).hasToString("VC1/2627/000001");
        assertThat(next(A, FA, "voucher", LocalDate.of(2027, 3, 31))).hasToString("VC1/2627/000002");
        assertThat(next(A, FA, "voucher", LocalDate.of(2027, 4, 1))).hasToString("VC1/2728/000001");
    }

    @Test void offlineCounterHasItsOwnSeries() {
        numbers.configure(A, FA, "bill:C1", "AC1");
        assertThat(next(A, FA, "bill:C1", DEC_2026)).hasToString("AC1/2627/000001");
    }

    // Tests share one database, so each uses series names no other test uses.
    @Test void rulesAreEnforced() {
        numbers.configure(A, FA, "sample-docs", "ADM");
        assertThatThrownBy(() -> numbers.configure(A, FA, "lab-report", "ADM"))
            .isInstanceOfSatisfying(UserError.class, e -> assertThat(e.code()).isEqualTo("prefix-in-use"));
        assertThatThrownBy(() -> numbers.configure(A, FA, "sample-docs", "AD2"))
            .isInstanceOfSatisfying(UserError.class, e -> assertThat(e.code()).isEqualTo("series-exists"));
        assertThatThrownBy(() -> numbers.configure(A, FA, "Bill", "X"))
            .isInstanceOfSatisfying(UserError.class, e -> assertThat(e.code()).isEqualTo("bad-series-name"));
        assertThatThrownBy(() -> next(A, FA, "payslip", DEC_2026))
            .isInstanceOfSatisfying(UserError.class, e -> assertThat(e.code()).isEqualTo("series-not-set-up"));
        assertThatThrownBy(() -> numbers.next(A, FA, "sample-docs", DEC_2026))          // outside a transaction
            .isInstanceOf(org.springframework.transaction.IllegalTransactionStateException.class);
    }

    @Test void anotherHospitalCannotUseThisHospitalsSeries() {
        numbers.configure(A, FA, "claim", "CL1");
        // Clinic B asking for Hospital A's branch sees no configuration, because row-level security hides it.
        assertThatThrownBy(() -> next(B, FA, "claim", DEC_2026))
            .isInstanceOfSatisfying(UserError.class, e -> assertThat(e.code()).isEqualTo("series-not-set-up"));
    }
}
