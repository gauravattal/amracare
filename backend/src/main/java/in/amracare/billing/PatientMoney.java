package in.amracare.billing;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * DEV-057: what a patient's money at a branch is, read for the in-patient running bill (handbook 9aq). Reads only:
 * deposits are taken as advances through {@link Payments} (the balance lock and the allocation ledger, handbook 9y),
 * and spending them stays with billing. Joins the caller's transaction, which has set the tenant scope.
 */
@Service
public class PatientMoney {
    private final JdbcClient jdbc;
    private final Allocations allocations;

    PatientMoney(JdbcClient jdbc, Allocations allocations) { this.jdbc = jdbc; this.allocations = allocations; }

    /** A paid advance (money taken from the patient's account, not at a bill). */
    public record Advance(UUID paymentId, String receipt, String method, long amountPaise, Instant paidAt, String takenBy) {}

    /** Paid money not yet spent on a bill or refunded, at the branch. */
    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    public long balance(UUID branch, UUID patient) { return allocations.balance(branch, patient); }

    /** The patient's paid advances at the branch since a moment, oldest first. */
    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    public List<Advance> advancesSince(UUID branch, UUID patient, Instant since) {
        return jdbc.sql("""
                SELECT id, number, method, amount_paise, paid_at, created_name FROM payment
                 WHERE facility_id = ? AND patient_id = ? AND bill_id IS NULL AND status = 'PAID' AND method <> 'CREDIT_NOTE' AND paid_at >= ?
                 ORDER BY paid_at, id""").params(branch, patient, java.sql.Timestamp.from(since))
            .query((rs, n) -> new Advance(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getLong(4), rs.getTimestamp(5).toInstant(), rs.getString(6))).list();
    }

    /** DEV-060: what the patient still owes on a final bill (after credit notes, the payer's share and what is paid). */
    public long dueOnBill(UUID bill, long payablePaise) { return Math.max(0, allocations.net(bill, payablePaise) - allocations.onBill(bill)); }
}
