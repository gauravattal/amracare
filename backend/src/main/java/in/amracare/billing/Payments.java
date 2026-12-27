package in.amracare.billing;

import in.amracare.audit.AuditLog;
import in.amracare.billing.AccountDtos.*;
import in.amracare.billing.PaymentDtos.*;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.identity.StaffNames;
import in.amracare.numbering.NumberSeries;
import in.amracare.patient.PatientRegistry;
import in.amracare.pharmacy.DispensedForBilling;
import in.amracare.shared.Ids;
import in.amracare.shared.IstClock;
import in.amracare.shared.Money;
import in.amracare.shared.UserError;
import in.amracare.tenancy.Facilities;
import in.amracare.tenancy.TenantScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.HtmlUtils;

import java.sql.Timestamp;
import java.time.*;
import java.util.*;

/**
 * Payments, the patient's balance and its use on bills (handbook 9x, 9y).
 * <p>
 * DEV-041: cash and card-machine payments are paid at once and get a receipt number from the branch's gap-free
 * `receipt` series. A UPI payment is an order at the gateway: it waits (PENDING, no number) until the gateway says
 * paid, through its webhook or a status check. EC-37: webhooks and checks are idempotent on the gateway's order and
 * payment ids, only move a payment forward, and while one UPI payment waits the bill (or, for an advance, the patient)
 * takes no other. EC-38: a payment is never treated as failed while the gateway may still pay it.
 * <p>
 * DEV-042 (EC-39): every payment belongs to a patient. Money taken at a bill is allocated to it; an advance is taken
 * without a bill. What is not allocated is the patient's balance at the branch, which pays bills ("Use balance",
 * "Settle open bills"), is refunded ({@link Refunds}) or waits. A UPI payment that lands after the bill was paid
 * another way, a credit note on a paid bill and a cancelled bill all leave money in the balance. Every allocation
 * takes the patient's balance lock, then the bill row.
 */
@Service
public class Payments {
    private static final Logger log = LoggerFactory.getLogger(Payments.class);
    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final Clock clock;
    private final NumberSeries numbers;
    private final PaymentGateway gateway;
    private final PatientRegistry patients;
    private final DispensedForBilling pharmacy;
    private final Facilities facilities;
    private final ApplicationEventPublisher events;
    private final Allocations allocations;
    private final Refunds refunds;
    private final CreditNotes creditNotes;

    Payments(JdbcClient jdbc, AuditLog audit, Clock clock, NumberSeries numbers, PaymentGateway gateway, PatientRegistry patients,
             DispensedForBilling pharmacy, Facilities facilities, ApplicationEventPublisher events, Allocations allocations, Refunds refunds,
             CreditNotes creditNotes) {
        this.jdbc = jdbc; this.audit = audit; this.clock = clock; this.numbers = numbers; this.gateway = gateway; this.patients = patients;
        this.pharmacy = pharmacy; this.facilities = facilities; this.events = events; this.allocations = allocations; this.refunds = refunds;
        this.creditNotes = creditNotes;
    }

    // ---------------------------------------------------------------- a bill

    @Transactional
    public Account account(CurrentUser user, UUID branch, UUID billId) {
        requireRead(user, branch);
        TenantScope.apply(jdbc, user.tenantId());
        bill(billId, branch, false);
        return accountOf(user, branch, billId);
    }

    @Transactional
    public Payment cash(CurrentUser user, UUID branch, UUID billId, CashOrCard in) { return direct(user, branch, billId, null, in, Method.CASH); }

    @Transactional
    public Payment card(CurrentUser user, UUID branch, UUID billId, CashOrCard in) { return direct(user, branch, billId, null, in, Method.CARD); }

    @Transactional
    public UpiPayment startUpi(CurrentUser user, UUID branch, UUID billId, UpiStart in) { return upiStart(user, branch, billId, null, in); }

    /** Pays the bill from the patient's balance (oldest money first): the amount given, or as much as both allow. */
    @Transactional
    public Account useBalance(CurrentUser user, UUID branch, UUID billId, UseBalance in) {
        Access.require(user, Permission.PAYMENT_COLLECT, branch);
        TenantScope.apply(jdbc, user.tenantId());
        Bill head = bill(billId, branch, false);
        allocations.lockPatient(branch, head.patient());
        long balance = allocations.balance(branch, head.patient());
        Bill b = collectable(billId, branch, 1);
        long due = due(b);
        long amount = in == null || in.amount() == null || in.amount().isBlank() ? Math.min(balance, due) : Money.parse(in.amount()).paise();
        if (balance <= 0) throw new UserError("no-balance", "This patient has no balance to use.");
        if (amount <= 0 || amount > balance) throw new UserError("more-than-balance", "Only ₹" + Bills.rupees(balance) + " is in the patient's balance.");
        if (amount > due) throw new UserError("more-than-due", "Only ₹" + Bills.rupees(due) + " is due on this bill.");
        allocations.fromBalance(user.tenantId(), branch, b.patient(), Allocations.Target.bill(billId), amount, "BALANCE", user.userId());
        audit.record("billing.balance_used", "bill", billId, branch, Map.of("bill", b.number(), "amount", Bills.rupees(amount)));
        return accountOf(user, branch, billId);
    }

    @Transactional
    public Payment useCreditNote(CurrentUser user, UUID branch, UUID billId, UseCreditNote in) {
        Access.require(user, Permission.PAYMENT_COLLECT, branch);
        var note = pharmacy.creditNote(user.tenantId(), in.creditNoteId()).orElseThrow(() -> new UserError("credit-note-not-found", "That credit note was not found."));
        TenantScope.apply(jdbc, user.tenantId());
        Bill head = bill(billId, branch, false);
        if (!note.patientId().equals(head.patient())) throw new UserError("credit-note-other-patient", "That credit note is another patient's.");
        allocations.lockPatient(branch, head.patient());
        lockCreditNote(note.id());
        long left = note.creditPaise() - creditUsed(note.id());
        if (left <= 0) throw new UserError("credit-note-used", "Credit note " + note.number() + " has been used.");
        Bill b = collectable(billId, branch, 1);
        long amount = Math.min(left, due(b));
        UUID id = insertPaid(user, branch, b.patient(), billId, Method.CREDIT_NOTE, amount, null, note.id());
        allocations.toBill(user.tenantId(), branch, b.patient(), id, billId, amount, "PAID", user.userId());
        received(user.tenantId(), branch, billId, b.number(), id, amount, Method.CREDIT_NOTE);
        return payment(id, billId);
    }

    @Transactional
    public List<CreditNoteBalance> creditNotes(CurrentUser user, UUID branch, UUID patientId) {
        requireRead(user, branch);
        var notes = pharmacy.creditNotes(user.tenantId(), branch, patientId);
        TenantScope.apply(jdbc, user.tenantId());
        return notes.stream().map(n -> new CreditNoteBalance(n.id(), n.number(), Bills.rupees(n.creditPaise()), Bills.rupees(n.creditPaise() - creditUsed(n.id())),
            n.returnedAt())).filter(n -> Money.parse(n.remaining()).paise() > 0).toList();
    }

    /**
     * DEV-043 (EC-56): cash taken on an offline counter against the bill made there. The receipt number came from
     * the device's own series (receipt:<code>, prefix R<code>); the series must give the same number.
     */
    @Transactional
    public Payment recordOfflineCash(CurrentUser user, UUID branch, UUID billId, long amount, String deviceCode, String expectedNumber,
                                     LocalDate date, Instant at) {
        Access.require(user, Permission.PAYMENT_COLLECT, branch);
        TenantScope.apply(jdbc, user.tenantId());
        if (amount <= 0) throw new UserError("bad-amount", "Enter an amount.");
        Bill head = bill(billId, branch, false);
        allocations.lockPatient(branch, head.patient());
        Bill b = collectable(billId, branch, amount);
        String series = "receipt:" + deviceCode;
        numbers.ensure(user.tenantId(), branch, series, "R" + deviceCode);
        String number = numbers.next(user.tenantId(), branch, series, date).toString();
        if (!number.equals(expectedNumber))
            throw new UserError("offline-number-mismatch", "The counter printed receipt " + expectedNumber + " but its series is at " + number + ".");
        TenantScope.apply(jdbc, user.tenantId());
        UUID id = Ids.newId();
        jdbc.sql("""
            INSERT INTO payment (id, tenant_id, facility_id, bill_id, patient_id, number, method, amount_paise, status, created_at, created_by, created_name, paid_at)
            VALUES (?, ?, ?, ?, ?, ?, 'CASH', ?, 'PAID', ?, ?, ?, ?)""")
            .params(id, user.tenantId(), branch, billId, b.patient(), number, amount, Timestamp.from(at), user.userId(), StaffNames.of(user), Timestamp.from(at)).update();
        allocations.toBill(user.tenantId(), branch, b.patient(), id, billId, amount, "PAID", user.userId());
        received(user.tenantId(), branch, billId, b.number(), id, amount, Method.CASH);
        return payment(id, billId);
    }

    // ---------------------------------------------------------------- the patient (EC-39)

    @Transactional
    public PatientAccount patientAccount(CurrentUser user, UUID branch, UUID patient) {
        requireRead(user, branch);
        String name = patientName(user, patient);
        TenantScope.apply(jdbc, user.tenantId());
        return patientAccount(user, branch, patient, name);
    }

    @Transactional
    public Payment advanceCash(CurrentUser user, UUID branch, UUID patient, CashOrCard in) { return direct(user, branch, null, patient, in, Method.CASH); }

    @Transactional
    public Payment advanceCard(CurrentUser user, UUID branch, UUID patient, CashOrCard in) { return direct(user, branch, null, patient, in, Method.CARD); }

    @Transactional
    public UpiPayment advanceUpi(CurrentUser user, UUID branch, UUID patient, UpiStart in) { return upiStart(user, branch, null, patient, in); }

    /** EC-39: spends the balance on the patient's open bills at the branch, oldest bill first. */
    @Transactional
    public Settled settle(CurrentUser user, UUID branch, UUID patient) {
        Access.require(user, Permission.PAYMENT_COLLECT, branch);
        patientName(user, patient);
        TenantScope.apply(jdbc, user.tenantId());
        allocations.lockPatient(branch, patient);
        long used = 0;
        for (UUID billId : openBillIds(branch, patient)) {
            long balance = allocations.balance(branch, patient);
            if (balance <= 0) break;
            Bill b = bill(billId, branch, true);
            if (pending(billId) != null) continue;   // EC-37: a bill with a UPI payment waiting is left alone
            long take = Math.min(balance, due(b));
            if (take <= 0) continue;
            allocations.fromBalance(user.tenantId(), branch, patient, Allocations.Target.bill(billId), take, "BALANCE", user.userId());
            used += take;
        }
        if (used == 0) throw new UserError("nothing-to-settle", "There is no balance to use, or no bill is due.");
        audit.record("billing.balance_settled", "patient", patient, branch, Map.of("amount", Bills.rupees(used)));
        return new Settled(Bills.rupees(used), openBills(branch, patient));
    }

    // ---------------------------------------------------------------- UPI

    /** EC-38: the counter's "Check" asks the gateway now and applies the answer. */
    @Transactional
    public Payment checkUpi(CurrentUser user, UUID branch, UUID paymentId) {
        Access.require(user, Permission.PAYMENT_COLLECT, branch);
        TenantScope.apply(jdbc, user.tenantId());
        var p = upi(paymentId, branch);
        apply(user.tenantId(), paymentId, gateway.status(p.orderId()), "check");
        return payment(paymentId, p.bill());
    }

    /** The patient will pay another way. The gateway is asked first: if it was paid after all, the payment comes back PAID instead. */
    @Transactional
    public Payment cancelUpi(CurrentUser user, UUID branch, UUID paymentId, CancelUpi in) {
        Access.require(user, Permission.PAYMENT_COLLECT, branch);
        TenantScope.apply(jdbc, user.tenantId());
        var p = upi(paymentId, branch);
        var st = gateway.status(p.orderId());
        if (st.state() == PaymentGateway.State.PAID) {
            apply(user.tenantId(), paymentId, st, "check");   // kept: the answer is the payment, now PAID
            return payment(paymentId, p.bill());
        }
        int n = jdbc.sql("UPDATE payment SET status = 'FAILED', failed_at = ?, failure_reason = ?, checked_at = ? WHERE id = ? AND status = 'PENDING'")
            .params(now(), "Stopped at the counter: " + in.reason().strip(), now(), paymentId).update();
        if (n == 0) throw new UserError("payment-not-pending", "This payment is no longer waiting.");
        gateway.cancel(p.orderId());   // the order stays watched: if money lands anyway it still counts (EC-38)
        audit.record("billing.upi_cancelled", "payment", paymentId, branch, Map.of("reason", in.reason().strip()));
        return payment(paymentId, p.bill());
    }

    // ---------------------------------------------------------------- refunds (kept from DEV-041; now from the balance)

    /** Gives back money in the patient's balance, naming this bill (BILL_CANCEL; cash up to the branch limit). */
    @Transactional
    public Refund refundBill(CurrentUser user, UUID branch, UUID billId, RefundInput in) {
        Access.require(user, Permission.BILL_CANCEL, branch);
        TenantScope.apply(jdbc, user.tenantId());
        Bill b = bill(billId, branch, false);
        return refunds.cash(user, branch, b.patient(), new CashRefund(in.amount(), in.reason(), billId));
    }

    /** A return's credit note back in cash: the note's money goes into the balance, then out as a cash refund. */
    @Transactional
    public Refund refundCreditNote(CurrentUser user, UUID branch, UUID creditNoteId, RefundInput in) {
        Access.require(user, Permission.BILL_CANCEL, branch);
        var note = pharmacy.creditNote(user.tenantId(), creditNoteId).orElseThrow(() -> new UserError("credit-note-not-found", "That credit note was not found."));
        TenantScope.apply(jdbc, user.tenantId());
        if (!note.facilityId().equals(branch)) throw new UserError("credit-note-not-found", "That credit note is another branch's.");
        allocations.lockPatient(branch, note.patientId());
        lockCreditNote(note.id());
        long left = note.creditPaise() - creditUsed(note.id());
        long amount = Money.parse(in.amount()).paise();
        if (amount <= 0 || amount > left) throw new UserError("refund-too-big", "At most ₹" + Bills.rupees(Math.max(0, left)) + " is left on credit note " + note.number() + ".");
        UUID id = insertPaid(user, branch, note.patientId(), null, Method.CREDIT_NOTE, amount, null, note.id());
        received(user.tenantId(), branch, null, null, id, amount, Method.CREDIT_NOTE);
        return refunds.cash(user, branch, note.patientId(), new CashRefund(in.amount(), in.reason(), null));
    }

    // ---------------------------------------------------------------- the gateway's answers

    /** A gateway webhook: verified, then applied to the payment it names (EC-37: twice, late or never are all fine). */
    @Transactional
    public boolean webhook(String timestamp, String rawBody, String signature, tools.jackson.databind.JsonNode body) {
        if (!gateway.verify(timestamp, rawBody, signature)) return false;
        String orderId = body.path("data").path("order").path("order_id").asString("");
        var ref = jdbc.sql("SELECT tenant_id, payment_id FROM payment_ref WHERE gateway = ? AND gateway_order_id = ?").params(gateway.name(), orderId)
            .query((rs, n) -> new UUID[]{rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)}).optional();
        if (ref.isEmpty()) { log.warn("payment webhook for an unknown order {}", orderId); return true; }
        TenantScope.apply(jdbc, ref.get()[0]);
        var pay = body.path("data").path("payment");
        if ("SUCCESS".equals(pay.path("payment_status").asString("")))
            apply(ref.get()[0], ref.get()[1], new PaymentGateway.Status(PaymentGateway.State.PAID, pay.path("cf_payment_id").asString(),
                amountPaise(pay.path("payment_amount")), null), "webhook");
        else jdbc.sql("UPDATE payment SET checked_at = ? WHERE id = ?").params(now(), ref.get()[1]).update();   // a failed attempt: the order stays open
        return true;
    }

    /**
     * Applies a gateway answer. Only forward: PENDING → PAID or FAILED, and FAILED → PAID when money arrived after all.
     * When paid, as much as is still due goes to the bill it was taken at; the rest stays in the patient's balance.
     */
    void apply(UUID tenant, UUID paymentId, PaymentGateway.Status st, String via) {
        TenantScope.apply(jdbc, tenant);
        record Who(UUID facility, UUID patient) {}
        Who who = jdbc.sql("SELECT facility_id, patient_id FROM payment WHERE id = ?").param(paymentId)
            .query((rs, n) -> new Who(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class))).single();
        if (st.state() == PaymentGateway.State.PAID) allocations.lockPatient(who.facility(), who.patient());   // before the payment row: the lock order
        record P(String status, UUID bill, long amount, String gateway, String order) {}
        P p = jdbc.sql("SELECT status, bill_id, amount_paise, gateway, gateway_order_id FROM payment WHERE id = ? FOR UPDATE").param(paymentId)
            .query((rs, n) -> new P(rs.getString(1), rs.getObject(2, UUID.class), rs.getLong(3), rs.getString(4), rs.getString(5))).single();
        if (st.state() != PaymentGateway.State.PENDING)   // settled at the gateway: the status job stops asking
            jdbc.sql("UPDATE payment_ref SET open = false WHERE gateway = ? AND gateway_order_id = ? AND open").params(p.gateway(), p.order()).update();
        switch (st.state()) {
            case PAID -> {
                if (p.status().equals("PAID")) return;   // the same news again
                if (st.paidPaise() != 0 && st.paidPaise() != p.amount()) log.warn("payment {} paid {} paise, expected {}", paymentId, st.paidPaise(), p.amount());
                String number = receiptNumber(tenant, who.facility());
                TenantScope.apply(jdbc, tenant);
                jdbc.sql("UPDATE payment SET status = 'PAID', number = ?, paid_at = ?, gateway_payment_id = ?, checked_at = ? WHERE id = ?")
                    .params(number, now(), st.gatewayPaymentId(), now(), paymentId).update();
                long toBill = 0;
                if (p.bill() != null) {
                    Bill b = jdbc.sql("SELECT id, status, number, payable_paise, patient_id FROM bill WHERE id = ? FOR UPDATE").param(p.bill())
                        .query((rs, n) -> new Bill(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getLong(4), rs.getObject(5, UUID.class))).single();
                    toBill = Math.min(p.amount(), due(b));
                    allocations.toBill(tenant, who.facility(), who.patient(), paymentId, p.bill(), toBill, "PAID", "payments-" + via);
                }
                audit.recordSystem(tenant, "payments-" + via, "billing.upi_paid", "payment", paymentId, Map.of("receipt", number, "late", p.status().equals("FAILED"),
                    "toBalance", Bills.rupees(p.amount() - toBill)));
                events.publishEvent(new PaymentReceived(tenant, who.facility(), p.bill(), paymentId, number, p.amount(), Method.UPI.name()));
            }
            case FAILED -> jdbc.sql("UPDATE payment SET status = 'FAILED', failed_at = ?, failure_reason = ?, checked_at = ? WHERE id = ? AND status = 'PENDING'")
                .params(now(), st.failure() == null ? "failed" : st.failure(), now(), paymentId).update();
            case PENDING -> jdbc.sql("UPDATE payment SET checked_at = ? WHERE id = ?").params(now(), paymentId).update();
        }
    }

    // ---------------------------------------------------------------- reading

    @Transactional
    public Payment get(CurrentUser user, UUID branch, UUID id) {
        requireRead(user, branch);
        TenantScope.apply(jdbc, user.tenantId());
        UUID f = jdbc.sql("SELECT facility_id FROM payment WHERE id = ?").param(id).query(UUID.class).optional().orElse(null);
        if (!branch.equals(f)) throw new UserError("payment-not-found", "That payment was not found at this branch.");
        return payment(id, null);
    }

    /** A receipt to print, every value escaped. */
    @Transactional
    public String receipt(CurrentUser user, UUID branch, UUID id) {
        Payment p = get(user, branch, id);
        if (p.status() != Status.PAID) throw new UserError("payment-not-paid", "Only a paid payment has a receipt.");
        var h = facilities.header(user.tenantId(), branch).orElse(new Facilities.Header("", "", ""));
        TenantScope.apply(jdbc, user.tenantId());
        UUID patient = jdbc.sql("SELECT patient_id FROM payment WHERE id = ?").param(id).query(UUID.class).single();
        var facts = patients.clinicalFacts(user.tenantId(), patient).orElse(null);
        String how = switch (p.method()) {
            case CASH -> "Cash"; case CARD -> "Card (" + esc(p.cardReference()) + ")"; case UPI -> "UPI";
            case CREDIT_NOTE -> "Credit note " + esc(p.creditNoteNumber() == null ? "" : p.creditNoteNumber());
        };
        String against = p.billNumber() == null ? "Advance (kept as the patient's balance)" : "Bill " + esc(p.billNumber());
        return """
            <!DOCTYPE html><html lang="en"><head><meta charset="utf-8"><title>Receipt %s</title><style>
            @page { size: A6; margin: 6mm; } body { font-family: 'Noto Sans', Arial, sans-serif; font-size: 10pt; } h1 { font-size: 12pt; margin: 0; }
            </style></head><body><h1>%s</h1><p>%s, %s</p><p><b>Receipt %s</b> · %s<br>%s<br>Patient: %s%s</p>
            <p><b>Received ₹%s</b> by %s</p><p>%s</p></body></html>
            """.formatted(esc(p.number()), esc(h.hospital()), esc(h.branch()), esc(h.city()), esc(p.number()),
                LocalDate.ofInstant(p.paidAt(), IstClock.IST), against, facts == null ? "" : esc(facts.fullName()),
                facts == null || facts.number() == null ? "" : " (" + esc(facts.number()) + ")", p.amount(), how, esc(p.createdName()));
    }

    // ---------------------------------------------------------------- taking money

    private Payment direct(CurrentUser user, UUID branch, UUID billId, UUID patientId, CashOrCard in, Method method) {
        Access.require(user, Permission.PAYMENT_COLLECT, branch);
        if (method == Method.CARD && (in.cardReference() == null || in.cardReference().isBlank()))
            throw new UserError("card-reference-needed", "Enter the card machine's approval number.");
        if (billId == null) patientName(user, patientId);
        TenantScope.apply(jdbc, user.tenantId());
        long amount = Money.parse(in.amount()).paise();
        if (amount <= 0) throw new UserError("bad-amount", "Enter an amount.");
        UUID patient = billId == null ? patientId : bill(billId, branch, false).patient();
        allocations.lockPatient(branch, patient);
        Bill b = billId == null ? null : collectable(billId, branch, amount);
        if (b == null && pendingAdvance(branch, patient)) throw new UserError("upi-pending", "A UPI advance is waiting for this patient. Check it, or stop it, first.");
        UUID id = insertPaid(user, branch, patient, billId, method, amount, method == Method.CARD ? in.cardReference().strip() : null, null);
        if (b != null) allocations.toBill(user.tenantId(), branch, patient, id, billId, amount, "PAID", user.userId());
        received(user.tenantId(), branch, billId, b == null ? null : b.number(), id, amount, method);
        return payment(id, billId);
    }

    private UpiPayment upiStart(CurrentUser user, UUID branch, UUID billId, UUID patientId, UpiStart in) {
        Access.require(user, Permission.PAYMENT_COLLECT, branch);
        if (billId == null) patientName(user, patientId);
        TenantScope.apply(jdbc, user.tenantId());
        long amount = Money.parse(in.amount()).paise();
        if (amount <= 0) throw new UserError("bad-amount", "Enter an amount.");
        UUID patient = billId == null ? patientId : bill(billId, branch, false).patient();
        var started = upiOrder(user.tenantId(), branch, billId, patient, amount, user.userId(), StaffNames.of(user));
        audit.record("billing.upi_started", "payment", started.payment().id(), branch, Map.of("bill", billId == null ? "advance" : started.payment().billNumber(), "amount", Bills.rupees(amount)));
        return started;
    }

    /**
     * DEV-090: the patient app pays what is due on a final bill by UPI. The caller (patientapp) has checked that the
     * verified phone may open the patient's record and applied the tenant; there is no staff user. Same rules as at
     * the desk: one UPI payment waiting on a bill at a time, never more than is due; the webhook or the status job
     * marks it paid.
     */
    @Transactional
    public UpiPayment startUpiFromPatientApp(UUID tenant, UUID patient, UUID billId, String actorId, String actorName) {
        TenantScope.apply(jdbc, tenant);
        UUID branch = jdbc.sql("SELECT facility_id FROM bill WHERE id = ? AND patient_id = ?").params(billId, patient).query(UUID.class).optional()
            .orElseThrow(() -> new UserError("bill-not-found", "That bill was not found."));
        allocations.lockPatient(branch, patient);
        long due = due(bill(billId, branch, false));
        if (due <= 0) throw new UserError("more-than-due", "This bill is fully paid.");
        var started = upiOrder(tenant, branch, billId, patient, due, actorId, actorName);
        audit.recordSystem(tenant, "patient-app", "billing.upi_started", "payment", started.payment().id(),
            Map.of("bill", String.valueOf(started.payment().billNumber()), "amount", Bills.rupees(due), "by", actorId));
        return started;
    }

    private UpiPayment upiOrder(UUID tenant, UUID branch, UUID billId, UUID patient, long amount, String actorId, String actorName) {
        allocations.lockPatient(branch, patient);
        Bill b = billId == null ? null : collectable(billId, branch, amount);
        if (b == null && pendingAdvance(branch, patient)) throw new UserError("upi-pending", "A UPI advance is waiting for this patient. Check it, or stop it, first.");
        UUID id = Ids.newId();
        String orderId = "AC" + id.toString().replace("-", "");
        jdbc.sql("""
            INSERT INTO payment (id, tenant_id, facility_id, bill_id, patient_id, method, amount_paise, status, gateway, gateway_order_id, created_at, created_by, created_name)
            VALUES (?, ?, ?, ?, ?, 'UPI', ?, 'PENDING', ?, ?, ?, ?, ?)""")
            .params(id, tenant, branch, billId, patient, amount, gateway.name(), orderId, now(), actorId, actorName).update();
        jdbc.sql("INSERT INTO payment_ref (gateway, gateway_order_id, tenant_id, payment_id, created_at) VALUES (?, ?, ?, ?, ?)").params(gateway.name(), orderId, tenant, id, now()).update();
        var contact = patients.contact(tenant, patient).orElse(null);
        TenantScope.apply(jdbc, tenant);
        var order = gateway.createUpiOrder(orderId, amount, patient.toString(), contact == null ? null : contact.phone(), contact == null ? null : contact.fullName());
        return new UpiPayment(payment(id, billId), order.qrImage(), order.upiLink());
    }

    private UUID insertPaid(CurrentUser user, UUID branch, UUID patient, UUID billId, Method method, long amount, String cardRef, UUID creditNote) {
        UUID id = Ids.newId();
        String number = receiptNumber(user.tenantId(), branch);
        jdbc.sql("""
            INSERT INTO payment (id, tenant_id, facility_id, bill_id, patient_id, number, method, amount_paise, status, card_reference, credit_note_id,
                                 created_at, created_by, created_name, paid_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'PAID', ?, ?, ?, ?, ?, ?)""")
            .params(id, user.tenantId(), branch, billId, patient, number, method.name(), amount, cardRef, creditNote, now(), user.userId(), StaffNames.of(user), now())
            .update();
        return id;
    }

    // ---------------------------------------------------------------- helpers

    record Bill(UUID id, String status, String number, long payable, UUID patient) {}

    private Bill bill(UUID id, UUID branch, boolean lock) {
        return jdbc.sql("SELECT id, status, number, payable_paise, patient_id FROM bill WHERE id = ? AND facility_id = ?" + (lock ? " FOR UPDATE" : "")).params(id, branch)
            .query((rs, n) -> new Bill(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getLong(4), rs.getObject(5, UUID.class))).optional()
            .orElseThrow(() -> new UserError("bill-not-found", "That bill was not found at this branch."));
    }

    /** Locks the bill and checks that this much can be collected now (the caller holds the patient's lock). */
    private Bill collectable(UUID billId, UUID branch, long amount) {
        Bill b = bill(billId, branch, true);
        if (!b.status().equals("FINAL")) throw new UserError("bill-not-final", "Only a final bill can be paid.");
        if (pending(billId) != null) throw new UserError("upi-pending", "A UPI payment is waiting on this bill. Check it, or stop it, before taking another payment.");
        long due = due(b);
        if (amount <= 0) throw new UserError("bad-amount", "Enter an amount.");
        if (amount > due) throw new UserError("more-than-due", due == 0 ? "This bill is fully paid." : "Only ₹" + Bills.rupees(due) + " is due on this bill.");
        return b;
    }

    /** Still to collect: net (payable less approved credit notes) less what is allocated; nothing for a draft or cancelled bill. */
    private long due(Bill b) {
        return b.status().equals("FINAL") ? Math.max(0, allocations.net(b.id(), b.payable()) - allocations.onBill(b.id())) : 0;
    }

    private UUID pending(UUID billId) {
        return jdbc.sql("SELECT id FROM payment WHERE bill_id = ? AND status = 'PENDING'").param(billId).query(UUID.class).optional().orElse(null);
    }

    private boolean pendingAdvance(UUID branch, UUID patient) {
        return jdbc.sql("SELECT count(*) FROM payment WHERE facility_id = ? AND patient_id = ? AND bill_id IS NULL AND status = 'PENDING'")
            .params(branch, patient).query(Long.class).single() > 0;
    }

    private long creditUsed(UUID noteId) {
        return jdbc.sql("""
                SELECT (SELECT coalesce(sum(amount_paise), 0) FROM payment WHERE credit_note_id = ? AND status = 'PAID')
                     + (SELECT coalesce(sum(amount_paise), 0) FROM refund WHERE credit_note_id = ?)""").params(noteId, noteId).query(Long.class).single();
    }

    private void lockCreditNote(UUID noteId) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(?, 2))").param(noteId.toString()).query((rs, n) -> 1).list();
    }

    private record Upi(UUID id, String orderId, UUID bill) {}

    private Upi upi(UUID paymentId, UUID branch) {
        return jdbc.sql("SELECT id, gateway_order_id, bill_id FROM payment WHERE id = ? AND facility_id = ? AND method = 'UPI'").params(paymentId, branch)
            .query((rs, n) -> new Upi(rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, UUID.class))).optional()
            .orElseThrow(() -> new UserError("payment-not-found", "That UPI payment was not found at this branch."));
    }

    private Account accountOf(CurrentUser user, UUID branch, UUID billId) {
        Bill b = jdbc.sql("SELECT id, status, number, payable_paise, patient_id FROM bill WHERE id = ?").param(billId)
            .query((rs, n) -> new Bill(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getLong(4), rs.getObject(5, UUID.class))).single();
        var ids = jdbc.sql("""
                SELECT p.id FROM payment p WHERE p.bill_id = ? OR p.id IN (SELECT payment_id FROM payment_allocation WHERE bill_id = ?)
                ORDER BY p.created_at, p.id""").params(billId, billId).query(UUID.class).list();
        var payments = ids.stream().map(i -> payment(i, billId)).toList();
        var refundIds = jdbc.sql("SELECT id FROM refund WHERE bill_id = ? ORDER BY created_at, id").param(billId).query(UUID.class).list();
        var refundList = refundIds.stream().map(refunds::view).toList();
        Payment pending = payments.stream().filter(p -> p.status() == Status.PENDING).findFirst().orElse(null);
        long net = allocations.net(billId, b.payable());
        return new Account(billId, b.number(), b.status(), Bills.rupees(b.payable()), Bills.rupees(allocations.onBill(billId)), Bills.rupees(due(b)),
            Bills.rupees(Math.max(0, allocations.balance(branch, b.patient()))), pending, payments, refundList,
            Bills.rupees(b.payable() - net), Bills.rupees(net), creditNotes.forBill(user, branch, billId));
    }

    private PatientAccount patientAccount(CurrentUser user, UUID branch, UUID patient, String name) {
        var payments = jdbc.sql("SELECT id FROM payment WHERE facility_id = ? AND patient_id = ? ORDER BY created_at DESC, id DESC LIMIT 100")
            .params(branch, patient).query(UUID.class).list().stream().map(i -> payment(i, null)).toList();
        var refundList = jdbc.sql("SELECT id FROM refund WHERE facility_id = ? AND patient_id = ? ORDER BY created_at DESC, id DESC LIMIT 100")
            .params(branch, patient).query(UUID.class).list().stream().map(refunds::view).toList();
        var open = openBills(branch, patient);
        long due = open.stream().mapToLong(o -> Money.parse(o.due()).paise()).sum();
        Payment pending = payments.stream().filter(p -> p.status() == Status.PENDING && p.billNumber() == null).findFirst().orElse(null);
        return new PatientAccount(patient, name, Bills.rupees(Math.max(0, allocations.balance(branch, patient))), Bills.rupees(refunds.cashLimit(branch)),
            open, Bills.rupees(due), pending, payments, refundList, refunds.forPatient(user, branch, patient));
    }

    private List<UUID> openBillIds(UUID branch, UUID patient) {
        return jdbc.sql("SELECT id FROM bill WHERE facility_id = ? AND patient_id = ? AND status = 'FINAL' ORDER BY finalised_at, id")
            .params(branch, patient).query(UUID.class).list();
    }

    private List<OpenBill> openBills(UUID branch, UUID patient) {
        List<OpenBill> out = new ArrayList<>();
        for (UUID id : openBillIds(branch, patient)) {
            record R(String number, Timestamp at, long payable) {}
            R r = jdbc.sql("SELECT number, finalised_at, payable_paise FROM bill WHERE id = ?").param(id)
                .query((rs, n) -> new R(rs.getString(1), rs.getTimestamp(2), rs.getLong(3))).single();
            long net = allocations.net(id, r.payable()), paid = allocations.onBill(id);
            if (net - paid > 0) out.add(new OpenBill(id, r.number(), r.at().toInstant(), Bills.rupees(net), Bills.rupees(paid), Bills.rupees(net - paid)));
        }
        return out;
    }

    /** A payment; with a bill, `allocated` is what of it is on that bill, otherwise what is on any bill or refund. */
    private Payment payment(UUID id, UUID onBill) {
        return jdbc.sql("""
                SELECT p.*, r.number AS cn, b.number AS bill_number,
                       (SELECT coalesce(sum(a.amount_paise), 0) FROM payment_allocation a WHERE a.payment_id = p.id AND (?::uuid IS NULL OR a.bill_id = ?::uuid)) AS here,
                       (SELECT coalesce(sum(a.amount_paise), 0) FROM payment_allocation a WHERE a.payment_id = p.id) AS used
                FROM payment p LEFT JOIN dispense_return r ON r.id = p.credit_note_id LEFT JOIN bill b ON b.id = p.bill_id WHERE p.id = ?""")
            .params(onBill, onBill, id)
            .query((rs, n) -> {
                boolean paid = rs.getString("status").equals("PAID");
                return new Payment(id, rs.getString("number"), Method.valueOf(rs.getString("method")), Bills.rupees(rs.getLong("amount_paise")),
                    Status.valueOf(rs.getString("status")), rs.getString("card_reference"), rs.getString("cn"), rs.getString("gateway_order_id"), rs.getString("gateway"),
                    rs.getTimestamp("created_at").toInstant(), rs.getString("created_name"), ts(rs.getTimestamp("paid_at")), rs.getString("failure_reason"),
                    rs.getString("bill_number"), paid ? Bills.rupees(rs.getLong("here")) : null,
                    paid ? Bills.rupees(rs.getLong("amount_paise") - rs.getLong("used")) : null);
            }).single();
    }

    private void received(UUID tenant, UUID branch, UUID billId, String billNumber, UUID id, long amount, Method method) {
        String number = jdbc.sql("SELECT number FROM payment WHERE id = ?").param(id).query(String.class).single();
        audit.record("billing.payment_received", "payment", id, branch, Map.of("bill", billNumber == null ? "advance" : billNumber, "receipt", number,
            "amount", Bills.rupees(amount), "method", method.name()));
        events.publishEvent(new PaymentReceived(tenant, branch, billId, id, number, amount, method.name()));
    }

    private String receiptNumber(UUID tenant, UUID branch) {
        numbers.ensure(tenant, branch, "receipt", "R");
        String n = numbers.next(tenant, branch, "receipt", today()).toString();
        TenantScope.apply(jdbc, tenant);
        return n;
    }

    private String patientName(CurrentUser user, UUID patient) {
        return patients.clinicalFacts(user.tenantId(), patient).map(PatientRegistry.ClinicalFacts::fullName)
            .orElseThrow(() -> new UserError("patient-not-found", "That patient was not found."));
    }

    private static void requireRead(CurrentUser user, UUID branch) {
        if (!Access.can(user, Permission.PAYMENT_COLLECT, branch) && !Access.can(user, Permission.BILL_CREATE, branch)) Access.require(user, Permission.BILL_CANCEL, branch);
    }

    /** The gateway sends rupees as a number (Cashfree) or a string; never via double. */
    static long amountPaise(tools.jackson.databind.JsonNode n) {
        if (n == null || n.isMissingNode() || n.isNull()) return 0;
        String s = n.asString();
        try { return new java.math.BigDecimal(s.strip()).movePointRight(2).setScale(0, java.math.RoundingMode.HALF_UP).longValueExact(); }
        catch (RuntimeException e) { return 0; }
    }

    private static Instant ts(Timestamp t) { return t == null ? null : t.toInstant(); }
    private static String esc(String s) { return s == null ? "" : HtmlUtils.htmlEscape(s, "UTF-8"); }
    private Timestamp now() { return Timestamp.from(clock.instant()); }
    private LocalDate today() { return new IstClock(clock).today(); }
}
