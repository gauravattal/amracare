package in.amracare.billing;

import in.amracare.audit.AuditLog;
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
 * DEV-041 payments and refunds against final bills (handbook 9x). Cash and card-machine payments are paid at once and
 * get a receipt number from the branch's gap-free `receipt` series. A UPI payment is an order at the gateway: it waits
 * (PENDING, no number) until the gateway says paid, through its webhook or a status check (the counter's "Check" and a
 * background check every half minute). EC-37: webhooks and checks are idempotent on the gateway's order and payment ids,
 * only move a payment forward, and while one UPI payment waits the bill takes no other payment. EC-38: a payment is
 * never treated as failed while the gateway may still pay it; cancelling a waiting UPI payment first asks the gateway,
 * and a payment that succeeds later still counts (any excess shows as to refund). Credit notes from returns (9u) pay
 * bills of the same patient or are refunded in cash. Refunds (BILL_CANCEL) have their own `refund` series.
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

    Payments(JdbcClient jdbc, AuditLog audit, Clock clock, NumberSeries numbers, PaymentGateway gateway, PatientRegistry patients,
             DispensedForBilling pharmacy, Facilities facilities, ApplicationEventPublisher events) {
        this.jdbc = jdbc; this.audit = audit; this.clock = clock; this.numbers = numbers; this.gateway = gateway; this.patients = patients;
        this.pharmacy = pharmacy; this.facilities = facilities; this.events = events;
    }

    // ---------------------------------------------------------------- collecting

    @Transactional
    public Account account(CurrentUser user, UUID branch, UUID billId) {
        requireRead(user, branch);
        TenantScope.apply(jdbc, user.tenantId());
        bill(billId, branch, false);
        return account(billId);
    }

    @Transactional
    public Payment cash(CurrentUser user, UUID branch, UUID billId, CashOrCard in) { return direct(user, branch, billId, in, Method.CASH); }

    @Transactional
    public Payment card(CurrentUser user, UUID branch, UUID billId, CashOrCard in) {
        if (in.cardReference() == null || in.cardReference().isBlank()) throw new UserError("card-reference-needed", "Enter the card machine's approval number.");
        return direct(user, branch, billId, in, Method.CARD);
    }

    private Payment direct(CurrentUser user, UUID branch, UUID billId, CashOrCard in, Method method) {
        Access.require(user, Permission.PAYMENT_COLLECT, branch);
        TenantScope.apply(jdbc, user.tenantId());
        long amount = Money.parse(in.amount()).paise();
        Bill b = collectable(billId, branch, amount);
        UUID id = Ids.newId();
        String number = receiptNumber(user.tenantId(), branch);
        jdbc.sql("""
            INSERT INTO payment (id, tenant_id, facility_id, bill_id, number, method, amount_paise, status, card_reference, created_at, created_by, created_name, paid_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, 'PAID', ?, ?, ?, ?, ?)""")
            .params(id, user.tenantId(), branch, billId, number, method.name(), amount, method == Method.CARD ? in.cardReference().strip() : null, now(),
                user.userId(), StaffNames.of(user), now()).update();
        received(user.tenantId(), branch, b, id, number, amount, method);
        return payment(id);
    }

    @Transactional
    public UpiPayment startUpi(CurrentUser user, UUID branch, UUID billId, UpiStart in) {
        Access.require(user, Permission.PAYMENT_COLLECT, branch);
        TenantScope.apply(jdbc, user.tenantId());
        long amount = Money.parse(in.amount()).paise();
        Bill b = collectable(billId, branch, amount);
        UUID id = Ids.newId();
        String orderId = "AC" + id.toString().replace("-", "");
        jdbc.sql("""
            INSERT INTO payment (id, tenant_id, facility_id, bill_id, method, amount_paise, status, gateway, gateway_order_id, created_at, created_by, created_name)
            VALUES (?, ?, ?, ?, 'UPI', ?, 'PENDING', ?, ?, ?, ?, ?)""")
            .params(id, user.tenantId(), branch, billId, amount, gateway.name(), orderId, now(), user.userId(), StaffNames.of(user)).update();
        jdbc.sql("INSERT INTO payment_ref (gateway, gateway_order_id, tenant_id, payment_id, created_at) VALUES (?, ?, ?, ?, ?)").params(gateway.name(), orderId, user.tenantId(), id, now()).update();
        var contact = patients.contact(user.tenantId(), b.patient()).orElse(null);
        TenantScope.apply(jdbc, user.tenantId());
        var order = gateway.createUpiOrder(orderId, amount, b.patient().toString(), contact == null ? null : contact.phone(), contact == null ? null : contact.fullName());
        audit.record("billing.upi_started", "payment", id, branch, Map.of("bill", b.number(), "amount", Bills.rupees(amount)));
        return new UpiPayment(payment(id), order.qrImage(), order.upiLink());
    }

    /** EC-38: the counter's "Check" asks the gateway now and applies the answer. */
    @Transactional
    public Payment checkUpi(CurrentUser user, UUID branch, UUID paymentId) {
        Access.require(user, Permission.PAYMENT_COLLECT, branch);
        TenantScope.apply(jdbc, user.tenantId());
        var p = upi(paymentId, branch);
        apply(user.tenantId(), paymentId, gateway.status(p.orderId()), "check");
        return payment(paymentId);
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
            return payment(paymentId);
        }
        int n = jdbc.sql("UPDATE payment SET status = 'FAILED', failed_at = ?, failure_reason = ?, checked_at = ? WHERE id = ? AND status = 'PENDING'")
            .params(now(), "Stopped at the counter: " + in.reason().strip(), now(), paymentId).update();
        if (n == 0) throw new UserError("payment-not-pending", "This payment is no longer waiting.");
        gateway.cancel(p.orderId());   // the order stays watched: if money lands anyway it still counts (EC-38)
        audit.record("billing.upi_cancelled", "payment", paymentId, branch, Map.of("reason", in.reason().strip()));
        return payment(paymentId);
    }

    @Transactional
    public Payment useCreditNote(CurrentUser user, UUID branch, UUID billId, UseCreditNote in) {
        Access.require(user, Permission.PAYMENT_COLLECT, branch);
        var note = pharmacy.creditNote(user.tenantId(), in.creditNoteId()).orElseThrow(() -> new UserError("credit-note-not-found", "That credit note was not found."));
        TenantScope.apply(jdbc, user.tenantId());
        lockCreditNote(note.id());
        Bill b = bill(billId, branch, true);
        if (!note.patientId().equals(b.patient())) throw new UserError("credit-note-other-patient", "That credit note is another patient's.");
        long left = note.creditPaise() - creditUsed(note.id());
        if (left <= 0) throw new UserError("credit-note-used", "Credit note " + note.number() + " has been used.");
        long due = due(b);
        long amount = Math.min(left, due);
        collectable(billId, branch, amount);
        UUID id = Ids.newId();
        String number = receiptNumber(user.tenantId(), branch);
        jdbc.sql("""
            INSERT INTO payment (id, tenant_id, facility_id, bill_id, number, method, amount_paise, status, credit_note_id, created_at, created_by, created_name, paid_at)
            VALUES (?, ?, ?, ?, ?, 'CREDIT_NOTE', ?, 'PAID', ?, ?, ?, ?, ?)""")
            .params(id, user.tenantId(), branch, billId, number, amount, note.id(), now(), user.userId(), StaffNames.of(user), now()).update();
        received(user.tenantId(), branch, b, id, number, amount, Method.CREDIT_NOTE);
        return payment(id);
    }

    @Transactional
    public List<CreditNoteBalance> creditNotes(CurrentUser user, UUID branch, UUID patientId) {
        requireRead(user, branch);
        var notes = pharmacy.creditNotes(user.tenantId(), branch, patientId);
        TenantScope.apply(jdbc, user.tenantId());
        return notes.stream().map(n -> new CreditNoteBalance(n.id(), n.number(), Bills.rupees(n.creditPaise()), Bills.rupees(n.creditPaise() - creditUsed(n.id())),
            n.returnedAt())).filter(n -> Money.parse(n.remaining()).paise() > 0).toList();
    }

    // ---------------------------------------------------------------- refunds

    @Transactional
    public Refund refundBill(CurrentUser user, UUID branch, UUID billId, RefundInput in) {
        Access.require(user, Permission.BILL_CANCEL, branch);
        TenantScope.apply(jdbc, user.tenantId());
        Bill b = bill(billId, branch, true);
        long amount = Money.parse(in.amount()).paise();
        long most = toRefund(b);
        if (amount <= 0 || amount > most)
            throw new UserError("refund-too-big", most == 0 ? "Nothing on this bill is to be refunded." : "At most ₹" + Bills.rupees(most) + " can be refunded on this bill.");
        if (pending(billId) != null) throw new UserError("upi-pending", "A UPI payment is still waiting on this bill. Check it first.");
        return refund(user, branch, billId, null, amount, in.reason().strip());
    }

    @Transactional
    public Refund refundCreditNote(CurrentUser user, UUID branch, UUID creditNoteId, RefundInput in) {
        Access.require(user, Permission.BILL_CANCEL, branch);
        var note = pharmacy.creditNote(user.tenantId(), creditNoteId).orElseThrow(() -> new UserError("credit-note-not-found", "That credit note was not found."));
        TenantScope.apply(jdbc, user.tenantId());
        if (!note.facilityId().equals(branch)) throw new UserError("credit-note-not-found", "That credit note is another branch's.");
        lockCreditNote(note.id());
        long left = note.creditPaise() - creditUsed(note.id());
        long amount = Money.parse(in.amount()).paise();
        if (amount <= 0 || amount > left) throw new UserError("refund-too-big", "At most ₹" + Bills.rupees(Math.max(0, left)) + " is left on credit note " + note.number() + ".");
        return refund(user, branch, null, note.id(), amount, in.reason().strip());
    }

    private Refund refund(CurrentUser user, UUID branch, UUID billId, UUID noteId, long amount, String reason) {
        numbers.ensure(user.tenantId(), branch, "refund", "RF");
        String number = numbers.next(user.tenantId(), branch, "refund", today()).toString();
        TenantScope.apply(jdbc, user.tenantId());
        UUID id = Ids.newId();
        jdbc.sql("""
            INSERT INTO refund (id, tenant_id, facility_id, number, bill_id, credit_note_id, method, amount_paise, reason, created_at, created_by, created_name)
            VALUES (?, ?, ?, ?, ?, ?, 'CASH', ?, ?, ?, ?, ?)""")
            .params(id, user.tenantId(), branch, number, billId, noteId, amount, reason, now(), user.userId(), StaffNames.of(user)).update();
        audit.record("billing.refunded", "refund", id, branch, Map.of("number", number, "amount", Bills.rupees(amount), "reason", reason));
        return refundView(id);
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

    /** Applies a gateway answer. Only forward: PENDING → PAID or FAILED, and FAILED → PAID when money arrived after all. */
    void apply(UUID tenant, UUID paymentId, PaymentGateway.Status st, String via) {
        TenantScope.apply(jdbc, tenant);
        record P(String status, UUID facility, UUID bill, long amount, String gateway, String order) {}
        P p = jdbc.sql("SELECT status, facility_id, bill_id, amount_paise, gateway, gateway_order_id FROM payment WHERE id = ? FOR UPDATE").param(paymentId)
            .query((rs, n) -> new P(rs.getString(1), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class), rs.getLong(4), rs.getString(5), rs.getString(6))).single();
        if (st.state() != PaymentGateway.State.PENDING)   // settled at the gateway: the status job stops asking
            jdbc.sql("UPDATE payment_ref SET open = false WHERE gateway = ? AND gateway_order_id = ? AND open").params(p.gateway(), p.order()).update();
        switch (st.state()) {
            case PAID -> {
                if (p.status().equals("PAID")) return;   // the same news again
                if (st.paidPaise() != 0 && st.paidPaise() != p.amount()) log.warn("payment {} paid {} paise, expected {}", paymentId, st.paidPaise(), p.amount());
                String number = receiptNumber(tenant, p.facility());
                TenantScope.apply(jdbc, tenant);
                jdbc.sql("UPDATE payment SET status = 'PAID', number = ?, paid_at = ?, gateway_payment_id = ?, checked_at = ? WHERE id = ?")
                    .params(number, now(), st.gatewayPaymentId(), now(), paymentId).update();
                audit.recordSystem(tenant, "payments-" + via, "billing.upi_paid", "payment", paymentId, Map.of("receipt", number, "late", p.status().equals("FAILED")));
                events.publishEvent(new PaymentReceived(tenant, p.facility(), p.bill(), paymentId, number, p.amount(), Method.UPI.name()));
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
        Payment p = payment(id);
        UUID f = jdbc.sql("SELECT facility_id FROM payment WHERE id = ?").param(id).query(UUID.class).single();
        if (!f.equals(branch)) throw new UserError("payment-not-found", "That payment was not found at this branch.");
        return p;
    }

    /** A receipt to print, every value escaped. */
    @Transactional
    public String receipt(CurrentUser user, UUID branch, UUID id) {
        Payment p = get(user, branch, id);
        if (p.status() != Status.PAID) throw new UserError("payment-not-paid", "Only a paid payment has a receipt.");
        var h = facilities.header(user.tenantId(), branch).orElse(new Facilities.Header("", "", ""));
        TenantScope.apply(jdbc, user.tenantId());
        record B(String number, UUID patient) {}
        B b = jdbc.sql("SELECT b.number, b.patient_id FROM payment p JOIN bill b ON b.id = p.bill_id WHERE p.id = ?").param(id)
            .query((rs, n) -> new B(rs.getString(1), rs.getObject(2, UUID.class))).single();
        var facts = patients.clinicalFacts(user.tenantId(), b.patient()).orElse(null);
        String how = switch (p.method()) {
            case CASH -> "Cash"; case CARD -> "Card (" + esc(p.cardReference()) + ")"; case UPI -> "UPI";
            case CREDIT_NOTE -> "Credit note " + esc(p.creditNoteNumber() == null ? "" : p.creditNoteNumber());
        };
        return """
            <!DOCTYPE html><html lang="en"><head><meta charset="utf-8"><title>Receipt %s</title><style>
            @page { size: A6; margin: 6mm; } body { font-family: 'Noto Sans', Arial, sans-serif; font-size: 10pt; } h1 { font-size: 12pt; margin: 0; }
            </style></head><body><h1>%s</h1><p>%s, %s</p><p><b>Receipt %s</b> · %s<br>Bill %s<br>Patient: %s%s</p>
            <p><b>Received ₹%s</b> by %s</p><p>%s</p></body></html>
            """.formatted(esc(p.number()), esc(h.hospital()), esc(h.branch()), esc(h.city()), esc(p.number()),
                LocalDate.ofInstant(p.paidAt(), IstClock.IST), esc(b.number()), facts == null ? "" : esc(facts.fullName()),
                facts == null || facts.number() == null ? "" : " (" + esc(facts.number()) + ")", p.amount(), how, esc(p.createdName()));
    }

    // ---------------------------------------------------------------- helpers

    record Bill(UUID id, String status, String number, long payable, UUID patient) {}

    private Bill bill(UUID id, UUID branch, boolean lock) {
        return jdbc.sql("SELECT id, status, number, payable_paise, patient_id FROM bill WHERE id = ? AND facility_id = ?" + (lock ? " FOR UPDATE" : "")).params(id, branch)
            .query((rs, n) -> new Bill(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getLong(4), rs.getObject(5, UUID.class))).optional()
            .orElseThrow(() -> new UserError("bill-not-found", "That bill was not found at this branch."));
    }

    /** Locks the bill and checks that this much can be collected now. */
    private Bill collectable(UUID billId, UUID branch, long amount) {
        Bill b = bill(billId, branch, true);
        if (!b.status().equals("FINAL")) throw new UserError("bill-not-final", "Only a final bill can be paid.");
        if (pending(billId) != null) throw new UserError("upi-pending", "A UPI payment is waiting on this bill. Check it, or stop it, before taking another payment.");
        long due = due(b);
        if (amount <= 0) throw new UserError("bad-amount", "Enter an amount.");
        if (amount > due) throw new UserError("more-than-due", due == 0 ? "This bill is fully paid." : "Only ₹" + Bills.rupees(due) + " is due on this bill.");
        return b;
    }

    private long paid(UUID billId) {
        return jdbc.sql("SELECT coalesce(sum(amount_paise), 0) FROM payment WHERE bill_id = ? AND status = 'PAID'").param(billId).query(Long.class).single();
    }

    private long refunded(UUID billId) {
        return jdbc.sql("SELECT coalesce(sum(amount_paise), 0) FROM refund WHERE bill_id = ?").param(billId).query(Long.class).single();
    }

    private long due(Bill b) { return b.status().equals("FINAL") ? Math.max(0, b.payable() - (paid(b.id()) - refunded(b.id()))) : 0; }

    private long toRefund(Bill b) {
        long net = paid(b.id()) - refunded(b.id());
        return b.status().equals("CANCELLED") ? Math.max(0, net) : b.status().equals("FINAL") ? Math.max(0, net - b.payable()) : 0;
    }

    private UUID pending(UUID billId) {
        return jdbc.sql("SELECT id FROM payment WHERE bill_id = ? AND status = 'PENDING'").param(billId).query(UUID.class).optional().orElse(null);
    }

    private long creditUsed(UUID noteId) {
        return jdbc.sql("""
                SELECT (SELECT coalesce(sum(amount_paise), 0) FROM payment WHERE credit_note_id = ? AND status = 'PAID')
                     + (SELECT coalesce(sum(amount_paise), 0) FROM refund WHERE credit_note_id = ?)""").params(noteId, noteId).query(Long.class).single();
    }

    private void lockCreditNote(UUID noteId) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(?, 2))").param(noteId.toString()).query((rs, n) -> 1).list();
    }

    private record Upi(UUID id, String orderId) {}

    private Upi upi(UUID paymentId, UUID branch) {
        return jdbc.sql("SELECT id, gateway_order_id FROM payment WHERE id = ? AND facility_id = ? AND method = 'UPI'").params(paymentId, branch)
            .query((rs, n) -> new Upi(rs.getObject(1, UUID.class), rs.getString(2))).optional()
            .orElseThrow(() -> new UserError("payment-not-found", "That UPI payment was not found at this branch."));
    }

    private Account account(UUID billId) {
        Bill b = jdbc.sql("SELECT id, status, number, payable_paise, patient_id FROM bill WHERE id = ?").param(billId)
            .query((rs, n) -> new Bill(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getLong(4), rs.getObject(5, UUID.class))).single();
        var payments = jdbc.sql("SELECT id FROM payment WHERE bill_id = ? ORDER BY created_at").param(billId).query(UUID.class).list().stream().map(this::payment).toList();
        var refunds = jdbc.sql("SELECT id FROM refund WHERE bill_id = ? ORDER BY created_at").param(billId).query(UUID.class).list().stream().map(this::refundView).toList();
        Payment pending = payments.stream().filter(p -> p.status() == Status.PENDING).findFirst().orElse(null);
        return new Account(billId, b.number(), b.status(), Bills.rupees(b.payable()), Bills.rupees(paid(billId) - refunded(billId)), Bills.rupees(due(b)),
            Bills.rupees(toRefund(b)), pending, payments, refunds);
    }

    private Payment payment(UUID id) {
        return jdbc.sql("""
                SELECT p.*, r.number AS cn FROM payment p LEFT JOIN dispense_return r ON r.id = p.credit_note_id WHERE p.id = ?""").param(id)
            .query((rs, n) -> new Payment(id, rs.getString("number"), Method.valueOf(rs.getString("method")), Bills.rupees(rs.getLong("amount_paise")),
                Status.valueOf(rs.getString("status")), rs.getString("card_reference"), rs.getString("cn"), rs.getString("gateway_order_id"), rs.getString("gateway"),
                rs.getTimestamp("created_at").toInstant(), rs.getString("created_name"), ts(rs.getTimestamp("paid_at")), rs.getString("failure_reason"))).single();
    }

    private Refund refundView(UUID id) {
        return jdbc.sql("SELECT f.*, r.number AS cn FROM refund f LEFT JOIN dispense_return r ON r.id = f.credit_note_id WHERE f.id = ?").param(id)
            .query((rs, n) -> new Refund(id, rs.getString("number"), Bills.rupees(rs.getLong("amount_paise")), rs.getString("reason"), rs.getString("cn"),
                rs.getTimestamp("created_at").toInstant(), rs.getString("created_name"))).single();
    }

    private void received(UUID tenant, UUID branch, Bill b, UUID id, String number, long amount, Method method) {
        audit.record("billing.payment_received", "payment", id, branch, Map.of("bill", b.number(), "receipt", number, "amount", Bills.rupees(amount), "method", method.name()));
        events.publishEvent(new PaymentReceived(tenant, branch, b.id(), id, number, amount, method.name()));
    }

    private String receiptNumber(UUID tenant, UUID branch) {
        numbers.ensure(tenant, branch, "receipt", "R");
        String n = numbers.next(tenant, branch, "receipt", today()).toString();
        TenantScope.apply(jdbc, tenant);
        return n;
    }

    private static void requireRead(CurrentUser user, UUID branch) {
        if (!Access.can(user, Permission.PAYMENT_COLLECT, branch) && !Access.can(user, Permission.BILL_CREATE, branch)) Access.require(user, Permission.BILL_CANCEL, branch);
    }

    /** The gateway sends rupees as a number (Cashfree) or a string; never via double. */
    static long amountPaise(tools.jackson.databind.JsonNode n) {
        if (n == null || n.isMissingNode() || n.isNull()) return 0;
        String s = n.isString() ? n.asString() : n.asString();
        try { return new java.math.BigDecimal(s.strip()).movePointRight(2).setScale(0, java.math.RoundingMode.HALF_UP).longValueExact(); }
        catch (RuntimeException e) { return 0; }
    }

    private static Instant ts(Timestamp t) { return t == null ? null : t.toInstant(); }
    private static String esc(String s) { return s == null ? "" : HtmlUtils.htmlEscape(s, "UTF-8"); }
    private Timestamp now() { return Timestamp.from(clock.instant()); }
    private LocalDate today() { return new IstClock(clock).today(); }
}
