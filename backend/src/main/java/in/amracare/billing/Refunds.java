package in.amracare.billing;

import in.amracare.audit.AuditLog;
import in.amracare.billing.AccountDtos.*;
import in.amracare.billing.PaymentDtos.Refund;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.identity.StaffNames;
import in.amracare.numbering.NumberSeries;
import in.amracare.patient.PatientRegistry;
import in.amracare.shared.Ids;
import in.amracare.shared.IstClock;
import in.amracare.shared.Money;
import in.amracare.shared.UserError;
import in.amracare.tenancy.Facilities;
import in.amracare.tenancy.TenantScope;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.HtmlUtils;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * DEV-042 refunds (handbook 9y, EC-42). Refunds come out of the patient's balance at the branch (money paid and not
 * on a bill: an advance, a cancelled or credited bill, a late UPI payment, a return's credit note). Up to the branch's
 * cash limit (₹5,000 unless the admin changes it) they are paid in cash at once (BILL_CANCEL) with a numbered voucher
 * the patient signs. Above it they go by bank transfer: asked for with the patient's account, approved or rejected by
 * someone else with BILL_CANCEL, then marked paid with the bank's reference, which writes the numbered refund. The
 * money is held for the request from the moment it is asked for, so it cannot be spent twice; a rejection frees it.
 */
@Service
public class Refunds {
    static final long DEFAULT_CASH_LIMIT = 500_000;   // ₹5,000

    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final Clock clock;
    private final NumberSeries numbers;
    private final Allocations allocations;
    private final PatientRegistry patients;
    private final Facilities facilities;

    Refunds(JdbcClient jdbc, AuditLog audit, Clock clock, NumberSeries numbers, Allocations allocations, PatientRegistry patients, Facilities facilities) {
        this.jdbc = jdbc; this.audit = audit; this.clock = clock; this.numbers = numbers; this.allocations = allocations; this.patients = patients;
        this.facilities = facilities;
    }

    // ---------------------------------------------------------------- settings

    @Transactional
    public BillingSettings settings(CurrentUser user, UUID branch) {
        if (!Access.can(user, Permission.SETTINGS_MANAGE, branch) && !Access.can(user, Permission.BILL_CANCEL, branch)) Access.require(user, Permission.PAYMENT_COLLECT, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return new BillingSettings(Bills.rupees(cashLimit(branch)));
    }

    @Transactional
    public BillingSettings saveSettings(CurrentUser user, UUID branch, BillingSettings in) {
        Access.require(user, Permission.SETTINGS_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        long limit = Money.parse(in.cashRefundLimit()).paise();
        jdbc.sql("""
            INSERT INTO billing_setting (tenant_id, facility_id, cash_refund_limit_paise, updated_at, updated_by) VALUES (?, ?, ?, ?, ?)
            ON CONFLICT (facility_id) DO UPDATE SET cash_refund_limit_paise = EXCLUDED.cash_refund_limit_paise, updated_at = EXCLUDED.updated_at, updated_by = EXCLUDED.updated_by""")
            .params(user.tenantId(), branch, limit, now(), user.userId()).update();
        audit.record("billing.settings_changed", "facility", branch, branch, Map.of("cashRefundLimit", Bills.rupees(limit)));
        return new BillingSettings(Bills.rupees(limit));
    }

    long cashLimit(UUID branch) {
        return jdbc.sql("SELECT cash_refund_limit_paise FROM billing_setting WHERE facility_id = ?").param(branch).query(Long.class).optional().orElse(DEFAULT_CASH_LIMIT);
    }

    // ---------------------------------------------------------------- cash

    /** EC-42: cash from the balance, at most the branch's limit; the voucher is printed for the patient to sign. */
    @Transactional
    public Refund cash(CurrentUser user, UUID branch, UUID patient, CashRefund in) {
        Access.require(user, Permission.BILL_CANCEL, branch);
        TenantScope.apply(jdbc, user.tenantId());
        allocations.lockPatient(branch, patient);
        long amount = Money.parse(in.amount()).paise();
        checkSpendable(branch, patient, amount);
        long limit = cashLimit(branch);
        if (amount > limit) throw new UserError("refund-needs-transfer", "Refunds above ₹" + Bills.rupees(limit) + " go by bank transfer with approval.");
        UUID bill = in.billId() == null ? null : billAt(in.billId(), branch);
        UUID id = Ids.newId();
        String number = refundNumber(user.tenantId(), branch);
        jdbc.sql("""
            INSERT INTO refund (id, tenant_id, facility_id, number, patient_id, bill_id, method, amount_paise, reason, created_at, created_by, created_name)
            VALUES (?, ?, ?, ?, ?, ?, 'CASH', ?, ?, ?, ?, ?)""")
            .params(id, user.tenantId(), branch, number, patient, bill, amount, in.reason().strip(), now(), user.userId(), StaffNames.of(user)).update();
        allocations.fromBalance(user.tenantId(), branch, patient, Allocations.Target.refund(id), amount, "REFUND", user.userId());
        audit.record("billing.refunded", "refund", id, branch, Map.of("number", number, "amount", Bills.rupees(amount), "method", "CASH", "reason", in.reason().strip()));
        return view(id);
    }

    // ---------------------------------------------------------------- bank transfer

    @Transactional
    public RefundRequest request(CurrentUser user, UUID branch, UUID patient, RefundRequestInput in) {
        Access.require(user, Permission.BILL_CANCEL, branch);
        TenantScope.apply(jdbc, user.tenantId());
        allocations.lockPatient(branch, patient);
        long amount = Money.parse(in.amount()).paise();
        checkSpendable(branch, patient, amount);
        UUID bill = in.billId() == null ? null : billAt(in.billId(), branch);
        UUID id = Ids.newId();
        jdbc.sql("""
            INSERT INTO refund_request (id, tenant_id, facility_id, patient_id, bill_id, amount_paise, reason, account_name, account_number, ifsc, status,
                                        requested_at, requested_by, requested_name)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'REQUESTED', ?, ?, ?)""")
            .params(id, user.tenantId(), branch, patient, bill, amount, in.reason().strip(), in.accountName().strip(), in.accountNumber(), in.ifsc(), now(),
                user.userId(), StaffNames.of(user)).update();
        allocations.fromBalance(user.tenantId(), branch, patient, Allocations.Target.request(id), amount, "REFUND", user.userId());
        audit.record("billing.refund_requested", "refund_request", id, branch, Map.of("amount", Bills.rupees(amount), "account", masked(in.accountNumber())));
        return requestView(user, branch, id);
    }

    @Transactional
    public RefundRequest approve(CurrentUser user, UUID branch, UUID id, Decision in) {
        Access.require(user, Permission.BILL_CANCEL, branch);
        TenantScope.apply(jdbc, user.tenantId());
        var r = head(id, branch);
        if (!r.status().equals("REQUESTED")) throw new UserError("refund-request-decided", "This refund request has already been decided.");
        if (r.requestedBy().equals(user.userId())) throw new UserError("approver-same-person", "Someone else must approve or reject what you asked for.");
        jdbc.sql("UPDATE refund_request SET status = 'APPROVED', decided_at = ?, decided_by = ?, decided_name = ?, decision_note = ? WHERE id = ?")
            .params(now(), user.userId(), StaffNames.of(user), note(in.note()), id).update();
        audit.record("billing.refund_approved", "refund_request", id, branch, Map.of("amount", Bills.rupees(r.amount())));
        return requestView(user, branch, id);
    }

    @Transactional
    public RefundRequest reject(CurrentUser user, UUID branch, UUID id, Decision in) {
        Access.require(user, Permission.BILL_CANCEL, branch);
        TenantScope.apply(jdbc, user.tenantId());
        var r = head(id, branch);
        if (!r.status().equals("REQUESTED")) throw new UserError("refund-request-decided", "This refund request has already been decided.");
        if (r.requestedBy().equals(user.userId())) throw new UserError("approver-same-person", "Someone else must approve or reject what you asked for.");
        allocations.lockPatient(branch, r.patient());
        jdbc.sql("UPDATE refund_request SET status = 'REJECTED', decided_at = ?, decided_by = ?, decided_name = ?, decision_note = ? WHERE id = ?")
            .params(now(), user.userId(), StaffNames.of(user), note(in.note()), id).update();
        allocations.releaseRequest(user.tenantId(), branch, r.patient(), id, user.userId());
        audit.record("billing.refund_rejected", "refund_request", id, branch, Map.of("amount", Bills.rupees(r.amount())));
        return requestView(user, branch, id);
    }

    /** The money has gone from the hospital's bank: the refund is written with its number and the bank's reference. */
    @Transactional
    public RefundRequest transferred(CurrentUser user, UUID branch, UUID id, Transferred in) {
        Access.require(user, Permission.BILL_CANCEL, branch);
        TenantScope.apply(jdbc, user.tenantId());
        var r = head(id, branch);
        if (!r.status().equals("APPROVED")) throw new UserError("refund-not-approved", "Only an approved refund request can be marked paid.");
        String number = refundNumber(user.tenantId(), branch);
        UUID refund = Ids.newId();
        jdbc.sql("""
            INSERT INTO refund (id, tenant_id, facility_id, number, patient_id, bill_id, method, amount_paise, reason, request_id, bank_reference, created_at, created_by, created_name)
            SELECT ?, tenant_id, facility_id, ?, patient_id, bill_id, 'BANK_TRANSFER', amount_paise, reason, id, ?, ?, ?, ? FROM refund_request WHERE id = ?""")
            .params(refund, number, in.bankReference().strip(), now(), user.userId(), StaffNames.of(user), id).update();
        jdbc.sql("UPDATE refund_request SET status = 'PAID', refund_id = ? WHERE id = ?").params(refund, id).update();
        audit.record("billing.refunded", "refund", refund, branch, Map.of("number", number, "amount", Bills.rupees(r.amount()), "method", "BANK_TRANSFER",
            "bankReference", in.bankReference().strip()));
        return requestView(user, branch, id);
    }

    @Transactional
    public List<RefundRequest> requests(CurrentUser user, UUID branch, String status) {
        Access.require(user, Permission.BILL_CANCEL, branch);
        TenantScope.apply(jdbc, user.tenantId());
        String st = status == null || status.isBlank() ? "OPEN" : status;
        String where = st.equals("OPEN") ? "status IN ('REQUESTED', 'APPROVED')" : "status = ?";
        var q = jdbc.sql("SELECT id FROM refund_request WHERE facility_id = ? AND " + where + " ORDER BY requested_at LIMIT 200").param(branch);
        if (!st.equals("OPEN")) q = q.param(Approval.valueOf(st).name());
        return q.query(UUID.class).list().stream().map(i -> requestView(user, branch, i)).toList();
    }

    /** The patient's requests at the branch; the tenant is applied by the caller. */
    List<RefundRequest> forPatient(CurrentUser user, UUID branch, UUID patient) {
        if (!Access.can(user, Permission.BILL_CANCEL, branch)) return List.of();
        return jdbc.sql("SELECT id FROM refund_request WHERE facility_id = ? AND patient_id = ? ORDER BY requested_at").params(branch, patient).query(UUID.class).list()
            .stream().map(i -> requestView(user, branch, i)).toList();
    }

    // ---------------------------------------------------------------- voucher

    /** EC-42: a refund voucher with lines for the patient's and the cashier's signatures. */
    @Transactional
    public String voucher(CurrentUser user, UUID branch, UUID id) {
        if (!Access.can(user, Permission.BILL_CANCEL, branch)) Access.require(user, Permission.PAYMENT_COLLECT, branch);
        TenantScope.apply(jdbc, user.tenantId());
        record V(String number, UUID facility, UUID patient, String bill, String method, long amount, String reason, String bankRef, Timestamp at, String by) {}
        V v = jdbc.sql("""
                SELECT r.number, r.facility_id, r.patient_id, b.number, r.method, r.amount_paise, r.reason, r.bank_reference, r.created_at, r.created_name
                FROM refund r LEFT JOIN bill b ON b.id = r.bill_id WHERE r.id = ?""").param(id)
            .query((rs, n) -> new V(rs.getString(1), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class), rs.getString(4), rs.getString(5), rs.getLong(6),
                rs.getString(7), rs.getString(8), rs.getTimestamp(9), rs.getString(10))).optional()
            .filter(x -> x.facility().equals(branch)).orElseThrow(() -> new UserError("refund-not-found", "That refund was not found at this branch."));
        var h = facilities.header(user.tenantId(), branch).orElse(new Facilities.Header("", "", ""));
        var facts = patients.clinicalFacts(user.tenantId(), v.patient()).orElse(null);
        String how = v.method().equals("CASH") ? "in cash" : "by bank transfer (reference " + esc(v.bankRef()) + ")";
        return """
            <!DOCTYPE html><html lang="en"><head><meta charset="utf-8"><title>Refund %s</title><style>
            @page { size: A6; margin: 6mm; } body { font-family: 'Noto Sans', Arial, sans-serif; font-size: 10pt; } h1 { font-size: 12pt; margin: 0; }
            .sign { margin-top: 14mm; border-top: 1px solid #000; width: 60%%; padding-top: 2px; }
            </style></head><body><h1>%s</h1><p>%s, %s</p><p><b>Refund voucher %s</b> · %s%s<br>Patient: %s%s</p>
            <p><b>Paid back ₹%s</b> %s<br>Reason: %s</p>
            <p class="sign">Received by (patient or relative): name and signature</p><p class="sign">Paid by: %s</p></body></html>
            """.formatted(esc(v.number()), esc(h.hospital()), esc(h.branch()), esc(h.city()), esc(v.number()), LocalDate.ofInstant(v.at().toInstant(), IstClock.IST),
                v.bill() == null ? "" : " · bill " + esc(v.bill()), facts == null ? "" : esc(facts.fullName()),
                facts == null || facts.number() == null ? "" : " (" + esc(facts.number()) + ")", Bills.rupees(v.amount()), how, esc(v.reason()), esc(v.by()));
    }

    // ---------------------------------------------------------------- helpers

    private void checkSpendable(UUID branch, UUID patient, long amount) {
        if (pendingUpi(branch, patient)) throw new UserError("upi-pending", "A UPI payment of this patient is still waiting. Check it first.");
        long balance = allocations.balance(branch, patient);
        if (amount <= 0 || amount > balance)
            throw new UserError("refund-too-big", balance <= 0 ? "Nothing is there to give back." : "At most ₹" + Bills.rupees(balance) + " can be given back.");
    }

    boolean pendingUpi(UUID branch, UUID patient) {
        return jdbc.sql("SELECT count(*) FROM payment WHERE facility_id = ? AND patient_id = ? AND status = 'PENDING'").params(branch, patient).query(Long.class).single() > 0;
    }

    private UUID billAt(UUID bill, UUID branch) {
        return jdbc.sql("SELECT id FROM bill WHERE id = ? AND facility_id = ?").params(bill, branch).query(UUID.class).optional()
            .orElseThrow(() -> new UserError("bill-not-found", "That bill was not found at this branch."));
    }

    private String refundNumber(UUID tenant, UUID branch) {
        numbers.ensure(tenant, branch, "refund", "RF");
        String n = numbers.next(tenant, branch, "refund", new IstClock(clock).today()).toString();
        TenantScope.apply(jdbc, tenant);
        return n;
    }

    record Head(UUID id, UUID patient, long amount, String status, String requestedBy) {}

    private Head head(UUID id, UUID branch) {
        return jdbc.sql("SELECT id, patient_id, amount_paise, status, requested_by FROM refund_request WHERE id = ? AND facility_id = ? FOR UPDATE").params(id, branch)
            .query((rs, n) -> new Head(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getLong(3), rs.getString(4), rs.getString(5))).optional()
            .orElseThrow(() -> new UserError("refund-request-not-found", "That refund request was not found at this branch."));
    }

    Refund view(UUID id) {
        return jdbc.sql("""
                SELECT f.*, r.number AS cn, b.number AS bill_number FROM refund f LEFT JOIN dispense_return r ON r.id = f.credit_note_id
                LEFT JOIN bill b ON b.id = f.bill_id WHERE f.id = ?""").param(id)
            .query((rs, n) -> new Refund(id, rs.getString("number"), Bills.rupees(rs.getLong("amount_paise")), rs.getString("reason"), rs.getString("cn"),
                rs.getTimestamp("created_at").toInstant(), rs.getString("created_name"), rs.getString("method"), rs.getString("bank_reference"), rs.getString("bill_number")))
            .single();
    }

    private RefundRequest requestView(CurrentUser user, UUID branch, UUID id) {
        var r = jdbc.sql("""
                SELECT q.*, b.number AS bill_number, f.number AS refund_number, f.bank_reference FROM refund_request q
                LEFT JOIN bill b ON b.id = q.bill_id LEFT JOIN refund f ON f.id = q.refund_id WHERE q.id = ?""").param(id)
            .query((rs, n) -> {
                Approval st = Approval.valueOf(rs.getString("status"));
                return new RefundRequest(id, rs.getObject("patient_id", UUID.class), "", rs.getString("bill_number"), Bills.rupees(rs.getLong("amount_paise")),
                    rs.getString("reason"), rs.getString("account_name"), rs.getString("account_number"), rs.getString("ifsc"), st,
                    rs.getTimestamp("requested_at").toInstant(), rs.getString("requested_name"), ts(rs.getTimestamp("decided_at")), rs.getString("decided_name"),
                    rs.getString("decision_note"), rs.getString("refund_number"), rs.getString("bank_reference"),
                    st == Approval.REQUESTED && !rs.getString("requested_by").equals(user.userId()));
            }).single();
        String name = patients.clinicalFacts(user.tenantId(), r.patientId()).map(PatientRegistry.ClinicalFacts::fullName).orElse("");
        TenantScope.apply(jdbc, user.tenantId());
        return new RefundRequest(r.id(), r.patientId(), name, r.billNumber(), r.amount(), r.reason(), r.accountName(), r.accountNumber(), r.ifsc(), r.status(),
            r.requestedAt(), r.requestedName(), r.decidedAt(), r.decidedName(), r.decisionNote(), r.refundNumber(), r.bankReference(), r.canDecide());
    }

    static String masked(String account) { return "XXXX" + account.substring(Math.max(0, account.length() - 4)); }
    private static String note(String s) { return s == null || s.isBlank() ? null : s.strip(); }
    private static java.time.Instant ts(Timestamp t) { return t == null ? null : t.toInstant(); }
    private static String esc(String s) { return s == null ? "" : HtmlUtils.htmlEscape(s, "UTF-8"); }
    private Timestamp now() { return Timestamp.from(clock.instant()); }
}
