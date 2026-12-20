package in.amracare.billing;

import in.amracare.audit.AuditLog;
import in.amracare.billing.AccountDtos.*;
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

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * DEV-042 credit notes on final bills (handbook 9y). EC-40: a discount after the bill is posted is a credit note that
 * someone else with BILL_DISCOUNT approves; the bill never changes, its net (payable less approved credit notes) does,
 * and money paid beyond the new net goes back to the patient's balance. EC-43: cancelling a bill (BILL_CANCEL, in
 * {@link Bills#cancel}) writes a CANCEL credit note for what is left of it and moves everything paid on it to the
 * balance, from where it is refunded or kept; the bill's number stays used, marked cancelled. Approved credit notes
 * get a gap-free number from the branch's `bill-credit-note` series (prefix BCN) and carry their GST by rate.
 */
@Service
public class CreditNotes {
    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final Clock clock;
    private final NumberSeries numbers;
    private final Allocations allocations;
    private final PatientRegistry patients;
    private final Facilities facilities;

    CreditNotes(JdbcClient jdbc, AuditLog audit, Clock clock, NumberSeries numbers, Allocations allocations, PatientRegistry patients, Facilities facilities) {
        this.jdbc = jdbc; this.audit = audit; this.clock = clock; this.numbers = numbers; this.allocations = allocations; this.patients = patients;
        this.facilities = facilities;
    }

    record B(UUID id, String status, String number, long payable, UUID patient) {}

    @Transactional
    public BillCreditNote request(CurrentUser user, UUID branch, UUID billId, CreditNoteRequest in) {
        if (!Access.can(user, Permission.BILL_CREATE, branch)) Access.require(user, Permission.BILL_DISCOUNT, branch);
        TenantScope.apply(jdbc, user.tenantId());
        B b = bill(billId, branch, true);
        if (!b.status().equals("FINAL")) throw new UserError("bill-not-final", "A credit note is only for a final bill.");
        long amount = Money.parse(in.amount()).paise();
        long room = allocations.net(b.id(), b.payable()) - requested(b.id());
        if (amount <= 0 || amount > room)
            throw new UserError("credit-too-big", room <= 0 ? "Nothing is left on this bill to credit." : "At most ₹" + Bills.rupees(room) + " can be credited on this bill.");
        UUID id = Ids.newId();
        jdbc.sql("""
            INSERT INTO bill_credit_note (id, tenant_id, facility_id, bill_id, patient_id, kind, amount_paise, reason, status, requested_at, requested_by, requested_name)
            VALUES (?, ?, ?, ?, ?, 'DISCOUNT', ?, ?, 'REQUESTED', ?, ?, ?)""")
            .params(id, user.tenantId(), branch, b.id(), b.patient(), amount, in.reason().strip(), now(), user.userId(), StaffNames.of(user)).update();
        audit.record("billing.credit_note_requested", "bill_credit_note", id, branch, Map.of("bill", b.number(), "amount", Bills.rupees(amount)));
        return view(user, branch, id);
    }

    /** EC-40: someone other than the person who asked, with BILL_DISCOUNT. */
    @Transactional
    public BillCreditNote approve(CurrentUser user, UUID branch, UUID id, Decision in) {
        Access.require(user, Permission.BILL_DISCOUNT, branch);
        TenantScope.apply(jdbc, user.tenantId());
        var n = head(id, branch);
        decidable(user, n);
        allocations.lockPatient(branch, n.patient());
        B b = bill(n.bill(), branch, true);
        if (!b.status().equals("FINAL")) throw new UserError("bill-not-final", "The bill is no longer final.");
        long net = allocations.net(b.id(), b.payable());
        if (n.amount() > net) throw new UserError("credit-too-big", "Only ₹" + Bills.rupees(net) + " is left on this bill to credit.");
        issue(user.tenantId(), branch, id, b, n.amount(), user, in.note());
        long over = allocations.onBill(b.id()) - (net - n.amount());
        if (over > 0) allocations.releaseBill(user.tenantId(), branch, b.patient(), b.id(), over, "CREDIT_NOTE", user.userId());
        audit.record("billing.credit_note_approved", "bill_credit_note", id, branch, Map.of("bill", b.number(), "amount", Bills.rupees(n.amount()),
            "toBalance", Bills.rupees(Math.max(0, over))));
        return view(user, branch, id);
    }

    @Transactional
    public BillCreditNote reject(CurrentUser user, UUID branch, UUID id, Decision in) {
        Access.require(user, Permission.BILL_DISCOUNT, branch);
        TenantScope.apply(jdbc, user.tenantId());
        var n = head(id, branch);
        decidable(user, n);
        jdbc.sql("UPDATE bill_credit_note SET status = 'REJECTED', decided_at = ?, decided_by = ?, decided_name = ?, decision_note = ? WHERE id = ? AND status = 'REQUESTED'")
            .params(now(), user.userId(), StaffNames.of(user), note(in.note()), id).update();
        audit.record("billing.credit_note_rejected", "bill_credit_note", id, branch, Map.of("note", note(in.note()) == null ? "" : note(in.note())));
        return view(user, branch, id);
    }

    /** Credit notes waiting for approval at the branch. */
    @Transactional
    public List<BillCreditNote> waiting(CurrentUser user, UUID branch) {
        if (!Access.can(user, Permission.BILL_DISCOUNT, branch)) Access.require(user, Permission.BILL_CREATE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return jdbc.sql("SELECT id FROM bill_credit_note WHERE facility_id = ? AND status = 'REQUESTED' ORDER BY requested_at").param(branch).query(UUID.class).list()
            .stream().map(i -> view(user, branch, i)).toList();
    }

    /** A bill's credit notes; the tenant is applied by the caller. */
    List<BillCreditNote> forBill(CurrentUser user, UUID branch, UUID billId) {
        return jdbc.sql("SELECT id FROM bill_credit_note WHERE bill_id = ? ORDER BY requested_at").param(billId).query(UUID.class).list()
            .stream().map(i -> view(user, branch, i)).toList();
    }

    /**
     * EC-43, called by {@link Bills#cancel} with the patient's balance locked and the bill row locked: discounts still
     * waiting are rejected, a CANCEL credit note covers what is left of the bill, and every rupee on the bill moves to
     * the patient's balance.
     */
    void cancelBill(CurrentUser user, UUID branch, UUID billId, String reason) {
        B b = bill(billId, branch, false);
        jdbc.sql("UPDATE bill_credit_note SET status = 'REJECTED', decided_at = ?, decided_by = 'bill-cancelled', decided_name = ?, decision_note = 'The bill was cancelled' WHERE bill_id = ? AND status = 'REQUESTED'")
            .params(now(), StaffNames.of(user), billId).update();
        long left = allocations.net(billId, b.payable());
        if (left > 0) {
            UUID id = Ids.newId();
            jdbc.sql("""
                INSERT INTO bill_credit_note (id, tenant_id, facility_id, bill_id, patient_id, kind, amount_paise, reason, status, requested_at, requested_by, requested_name)
                VALUES (?, ?, ?, ?, ?, 'CANCEL', ?, ?, 'REQUESTED', ?, ?, ?)""")
                .params(id, user.tenantId(), branch, billId, b.patient(), left, reason, now(), user.userId(), StaffNames.of(user)).update();
            issue(user.tenantId(), branch, id, b, left, user, null);
        }
        long paid = allocations.onBill(billId);
        if (paid > 0) allocations.releaseBill(user.tenantId(), branch, b.patient(), billId, paid, "CANCELLED", user.userId());
    }

    /** A credit note to print: the original bill, the amount and its GST by rate. */
    @Transactional
    public String print(CurrentUser user, UUID branch, UUID id) {
        if (!Access.can(user, Permission.BILL_CREATE, branch) && !Access.can(user, Permission.BILL_DISCOUNT, branch)) Access.require(user, Permission.BILL_CANCEL, branch);
        TenantScope.apply(jdbc, user.tenantId());
        var v = view(user, branch, id);
        if (v.status() != Approval.APPROVED) throw new UserError("credit-note-not-approved", "Only an approved credit note can be printed.");
        var h = facilities.header(user.tenantId(), branch).orElse(new Facilities.Header("", "", ""));
        TenantScope.apply(jdbc, user.tenantId());
        record R(BigDecimal rate, long taxable, long cgst, long sgst, long amount) {}
        var rates = jdbc.sql("SELECT gst_rate, taxable_paise, cgst_paise, sgst_paise, amount_paise FROM bill_credit_note_rate WHERE credit_note_id = ? ORDER BY gst_rate").param(id)
            .query((rs, n) -> new R(rs.getBigDecimal(1).stripTrailingZeros(), rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getLong(5))).list();
        long roundOff = jdbc.sql("SELECT round_off_paise FROM bill_credit_note WHERE id = ?").param(id).query(Long.class).single();
        UUID patient = jdbc.sql("SELECT patient_id FROM bill_credit_note WHERE id = ?").param(id).query(UUID.class).single();
        var facts = patients.clinicalFacts(user.tenantId(), patient).orElse(null);
        StringBuilder rows = new StringBuilder();
        for (var r : rates) rows.append("<tr><td>").append(r.rate().toPlainString()).append("%</td><td class=\"r\">").append(Bills.rupees(r.taxable()))
            .append("</td><td class=\"r\">").append(Bills.rupees(r.cgst())).append("</td><td class=\"r\">").append(Bills.rupees(r.sgst()))
            .append("</td><td class=\"r\">").append(Bills.rupees(r.amount())).append("</td></tr>");
        return """
            <!DOCTYPE html><html lang="en"><head><meta charset="utf-8"><title>Credit note %s</title><style>
            @page { size: A5; margin: 8mm; } body { font-family: 'Noto Sans', Arial, sans-serif; font-size: 10pt; } h1 { font-size: 12pt; margin: 0; }
            table { border-collapse: collapse; width: 100%%; } td, th { border-bottom: 1px solid #ccc; padding: 2px 4px; text-align: left; } .r { text-align: right; }
            </style></head><body><h1>%s</h1><p>%s, %s</p><h2>Credit note %s</h2>
            <p>Date %s · against bill %s<br>Patient: %s%s<br>%s: %s</p>
            <table><thead><tr><th>GST</th><th class="r">Taxable ₹</th><th class="r">CGST ₹</th><th class="r">SGST ₹</th><th class="r">Amount ₹</th></tr></thead><tbody>%s</tbody></table>
            %s<p><b>Credit ₹%s</b></p><p>Asked for by %s · approved by %s</p></body></html>
            """.formatted(esc(v.number()), esc(h.hospital()), esc(h.branch()), esc(h.city()), esc(v.number()),
                LocalDate.ofInstant(v.decidedAt(), IstClock.IST), esc(v.billNumber()), facts == null ? "" : esc(facts.fullName()),
                facts == null || facts.number() == null ? "" : " (" + esc(facts.number()) + ")", v.kind() == Kind.CANCEL ? "Bill cancelled" : "Discount", esc(v.reason()),
                rows, roundOff == 0 ? "" : "<p>Round-off ₹" + Bills.rupees(roundOff) + "</p>", v.amount(), esc(v.requestedName()), esc(v.decidedName()));
    }

    // ---------------------------------------------------------------- helpers

    private void issue(UUID tenant, UUID branch, UUID id, B b, long amount, CurrentUser user, String note) {
        numbers.ensure(tenant, branch, "bill-credit-note", "BCN");
        String number = numbers.next(tenant, branch, "bill-credit-note", new IstClock(clock).today()).toString();
        TenantScope.apply(jdbc, tenant);
        var rates = jdbc.sql("""
                SELECT tax_rate, sum(taxable_paise), sum(cgst_paise), sum(sgst_paise), sum(amount_paise) FROM bill_line
                WHERE bill_id = ? AND NOT removed GROUP BY tax_rate ORDER BY tax_rate""").param(b.id())
            .query((rs, n) -> new BillMath.RateRow(rs.getBigDecimal(1), rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getLong(5))).list()
            .stream().filter(r -> r.amount() > 0).toList();
        long linesLeft = rates.stream().mapToLong(BillMath.RateRow::amount).sum() - credited(b.id());
        long roundOff = Math.max(0, Math.min(50, amount - Math.max(0, linesLeft)));
        long taxed = amount - roundOff;
        if (taxed > 0 && !rates.isEmpty()) for (var r : BillMath.creditSplit(rates, Math.min(taxed, rates.stream().mapToLong(BillMath.RateRow::amount).sum())))
            jdbc.sql("""
                INSERT INTO bill_credit_note_rate (tenant_id, credit_note_id, gst_rate, taxable_paise, cgst_paise, sgst_paise, amount_paise)
                VALUES (?, ?, ?, ?, ?, ?, ?)""").params(tenant, id, r.rate(), r.taxable(), r.cgst(), r.sgst(), r.amount()).update();
        int n = jdbc.sql("""
                UPDATE bill_credit_note SET status = 'APPROVED', number = ?, round_off_paise = ?, decided_at = ?, decided_by = ?, decided_name = ?, decision_note = ?
                WHERE id = ? AND status = 'REQUESTED'""")
            .params(number, roundOff, now(), user.userId(), StaffNames.of(user), note(note), id).update();
        if (n == 0) throw new UserError("credit-note-decided", "This credit note has already been decided.");
    }

    /** Taxed part of the bill's approved credit notes so far (so a later one never credits more GST than the bill had). */
    private long credited(UUID bill) {
        return jdbc.sql("SELECT coalesce(sum(amount_paise - round_off_paise), 0) FROM bill_credit_note WHERE bill_id = ? AND status = 'APPROVED'")
            .param(bill).query(Long.class).single();
    }

    private long requested(UUID bill) {
        return jdbc.sql("SELECT coalesce(sum(amount_paise), 0) FROM bill_credit_note WHERE bill_id = ? AND status = 'REQUESTED'").param(bill).query(Long.class).single();
    }

    private B bill(UUID id, UUID branch, boolean lock) {
        return jdbc.sql("SELECT id, status, number, payable_paise, patient_id FROM bill WHERE id = ? AND facility_id = ?" + (lock ? " FOR UPDATE" : "")).params(id, branch)
            .query((rs, n) -> new B(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getLong(4), rs.getObject(5, UUID.class))).optional()
            .orElseThrow(() -> new UserError("bill-not-found", "That bill was not found at this branch."));
    }

    record Head(UUID id, UUID bill, UUID patient, long amount, String status, String requestedBy) {}

    private Head head(UUID id, UUID branch) {
        return jdbc.sql("SELECT id, bill_id, patient_id, amount_paise, status, requested_by FROM bill_credit_note WHERE id = ? AND facility_id = ? FOR UPDATE").params(id, branch)
            .query((rs, n) -> new Head(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class), rs.getLong(4), rs.getString(5), rs.getString(6)))
            .optional().orElseThrow(() -> new UserError("credit-note-not-found", "That credit note was not found at this branch."));
    }

    private static void decidable(CurrentUser user, Head n) {
        if (!n.status().equals("REQUESTED")) throw new UserError("credit-note-decided", "This credit note has already been decided.");
        if (n.requestedBy().equals(user.userId())) throw new UserError("approver-same-person", "Someone else must approve or reject what you asked for.");
    }

    private BillCreditNote view(CurrentUser user, UUID branch, UUID id) {
        return jdbc.sql("SELECT c.*, b.number AS bill_number FROM bill_credit_note c JOIN bill b ON b.id = c.bill_id WHERE c.id = ?").param(id)
            .query((rs, n) -> {
                Approval st = Approval.valueOf(rs.getString("status"));
                return new BillCreditNote(id, rs.getObject("bill_id", UUID.class), rs.getString("bill_number"), Kind.valueOf(rs.getString("kind")), rs.getString("number"),
                    Bills.rupees(rs.getLong("amount_paise")), rs.getString("reason"), st, rs.getTimestamp("requested_at").toInstant(), rs.getString("requested_name"),
                    ts(rs.getTimestamp("decided_at")), rs.getString("decided_name"), rs.getString("decision_note"),
                    st == Approval.REQUESTED && !rs.getString("requested_by").equals(user.userId()) && Access.can(user, Permission.BILL_DISCOUNT, branch));
            }).single();
    }

    private static String note(String s) { return s == null || s.isBlank() ? null : s.strip(); }
    private static java.time.Instant ts(Timestamp t) { return t == null ? null : t.toInstant(); }
    private static String esc(String s) { return s == null ? "" : HtmlUtils.htmlEscape(s, "UTF-8"); }
    private Timestamp now() { return Timestamp.from(clock.instant()); }
}
