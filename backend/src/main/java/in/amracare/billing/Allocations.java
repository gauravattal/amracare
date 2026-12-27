package in.amracare.billing;

import in.amracare.shared.Ids;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * DEV-042 (handbook 9y, EC-39): the allocation ledger. Each paid payment's money goes, in insert-only rows, to bills,
 * cash refunds or bank-transfer refund requests; a negative row moves it back. What is not allocated is the patient's
 * balance at the branch (an advance). Every change takes the patient's balance lock first ({@link #lockPatient}), then
 * the bill row; callers keep that order so two desks cannot spend the same balance.
 * The tenant must already be applied; every method joins the caller's transaction.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
class Allocations {
    private final JdbcClient jdbc;
    private final Clock clock;
    private final ApplicationEventPublisher events;

    Allocations(JdbcClient jdbc, Clock clock, ApplicationEventPublisher events) { this.jdbc = jdbc; this.clock = clock; this.events = events; }

    /** Serialises everything that spends or moves this patient's money at this branch. */
    void lockPatient(UUID facility, UUID patient) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(?, 3))").param("balance:" + facility + ":" + patient).query((rs, n) -> 1).list();
    }

    /** The patient's unallocated money at the branch (paid payments less everything allocated from them). */
    long balance(UUID facility, UUID patient) {
        return jdbc.sql("""
                SELECT coalesce((SELECT sum(amount_paise) FROM payment WHERE facility_id = ? AND patient_id = ? AND status = 'PAID'), 0)
                     - coalesce((SELECT sum(amount_paise) FROM payment_allocation WHERE facility_id = ? AND patient_id = ?), 0)""")
            .params(facility, patient, facility, patient).query(Long.class).single();
    }

    /** Money allocated to a bill (net of moves back). */
    long onBill(UUID bill) {
        return jdbc.sql("SELECT coalesce(sum(amount_paise), 0) FROM payment_allocation WHERE bill_id = ?").param(bill).query(Long.class).single();
    }

    /** What the patient owes on the bill: payable less approved credit notes and less the payer's share (DEV-060), plus what a claim moved back to the patient (DEV-073). */
    long net(UUID bill, long payable) {
        return payable - jdbc.sql("SELECT coalesce((SELECT sum(amount_paise) FROM bill_credit_note WHERE bill_id = ? AND status = 'APPROVED'), 0)"
                + " + coalesce((SELECT amount_paise FROM bill_payer_share WHERE bill_id = ?), 0)"
                + " - coalesce((SELECT sum(amount_paise) FROM bill_payer_shortfall WHERE bill_id = ?), 0)")   // DEV-073: moved back to the patient
            .params(bill, bill, bill).query(Long.class).single();
    }

    long unallocated(UUID payment) {
        return jdbc.sql("""
                SELECT p.amount_paise - coalesce((SELECT sum(a.amount_paise) FROM payment_allocation a WHERE a.payment_id = p.id), 0)
                FROM payment p WHERE p.id = ? AND p.status = 'PAID'""").param(payment).query(Long.class).optional().orElse(0L);
    }

    /** Allocates one payment's money to a bill (a payment taken at the bill). */
    void toBill(UUID tenant, UUID facility, UUID patient, UUID payment, UUID bill, long amount, String reason, String by) {
        if (amount != 0) insert(tenant, facility, patient, payment, bill, null, null, amount, reason, by);
    }

    /** Spends the balance, oldest payment first, on a bill, a refund or a refund request; returns what was spent. */
    long fromBalance(UUID tenant, UUID facility, UUID patient, Target to, long most, String reason, String by) {
        long left = most;
        for (var p : openPayments(facility, patient)) {
            if (left <= 0) break;
            long take = Math.min(left, p.unallocated());
            insert(tenant, facility, patient, p.id(), to.bill(), to.refund(), to.request(), take, reason, by);
            left -= take;
        }
        return most - left;
    }

    /** Moves money on a bill (newest first) back to the balance; returns what moved. */
    long releaseBill(UUID tenant, UUID facility, UUID patient, UUID bill, long most, String reason, String by) {
        return release(tenant, facility, patient, "bill_id", bill, new Target(bill, null, null), most, reason, by);
    }

    /** Moves everything held for a refund request back to the balance (rejected). */
    long releaseRequest(UUID tenant, UUID facility, UUID patient, UUID request, String by) {
        return release(tenant, facility, patient, "refund_request_id", request, new Target(null, null, request), Long.MAX_VALUE, "REJECTED", by);
    }

    record Target(UUID bill, UUID refund, UUID request) {
        static Target bill(UUID id) { return new Target(id, null, null); }
        static Target refund(UUID id) { return new Target(null, id, null); }
        static Target request(UUID id) { return new Target(null, null, id); }
    }

    record Open(UUID id, long unallocated) {}

    private List<Open> openPayments(UUID facility, UUID patient) {
        return jdbc.sql("""
                SELECT p.id, p.amount_paise - coalesce((SELECT sum(a.amount_paise) FROM payment_allocation a WHERE a.payment_id = p.id), 0) AS left_paise
                FROM payment p WHERE p.facility_id = ? AND p.patient_id = ? AND p.status = 'PAID' ORDER BY p.paid_at, p.id""")
            .params(facility, patient).query((rs, n) -> new Open(rs.getObject(1, UUID.class), rs.getLong(2))).list()
            .stream().filter(o -> o.unallocated() > 0).toList();
    }

    private long release(UUID tenant, UUID facility, UUID patient, String column, UUID target, Target to, long most, String reason, String by) {
        record Held(UUID payment, long amount) {}
        var held = jdbc.sql("SELECT payment_id, sum(amount_paise), max(created_at) AS last FROM payment_allocation WHERE " + column
                + " = ? GROUP BY payment_id HAVING sum(amount_paise) > 0 ORDER BY last DESC, payment_id DESC").param(target)
            .query((rs, n) -> new Held(rs.getObject(1, UUID.class), rs.getLong(2))).list();
        long left = most;
        List<Held> moves = new ArrayList<>();
        for (var h : held) {
            if (left <= 0) break;
            long take = Math.min(left, h.amount());
            moves.add(new Held(h.payment(), take));
            left -= take;
        }
        for (var m : moves) insert(tenant, facility, patient, m.payment(), to.bill(), to.refund(), to.request(), -m.amount(), reason, by);
        return moves.stream().mapToLong(Held::amount).sum();
    }

    private void insert(UUID tenant, UUID facility, UUID patient, UUID payment, UUID bill, UUID refund, UUID request, long amount, String reason, String by) {
        jdbc.sql("""
            INSERT INTO payment_allocation (id, tenant_id, facility_id, patient_id, payment_id, bill_id, refund_id, refund_request_id, amount_paise, reason, created_at, created_by)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
            .params(Ids.newId(), tenant, facility, patient, payment, bill, refund, request, amount, reason, Timestamp.from(clock.instant()), by).update();
        if (bill != null) events.publishEvent(new BillMoneyChanged(tenant, facility, bill));   // DEV-075 payouts follow the money, in this transaction
    }
}
