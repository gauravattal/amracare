package in.amracare.billing;

import in.amracare.audit.AuditLog;
import in.amracare.billing.BillingDtos.*;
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
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.HtmlUtils;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * DEV-040 OPD bills (handbook 9w). A bill starts as a draft for a patient at the working branch; lines come from the
 * charge master or from medicines dispensed to the patient (each dispensed line on one bill only). Every change
 * recalculates the totals with {@link BillMath} (EC-44: line amounts in paise, one round-off to the rupee; EC-45: tax
 * per line from its category, a summary per rate). Finalising gives the bill its number from a gap-free series per
 * branch and financial year and makes it unchangeable; a final bill can only be cancelled (BILL_CANCEL, with a reason),
 * keeping its number. Drafts and finals are changed with the version the screen read.
 */
@Service
public class Bills {
    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final Clock clock;
    private final NumberSeries numbers;
    private final PatientRegistry patients;
    private final DispensedForBilling dispensed;
    private final Facilities facilities;
    private final ApplicationEventPublisher events;
    private final Allocations allocations;
    private final CreditNotes creditNotes;

    Bills(JdbcClient jdbc, AuditLog audit, Clock clock, NumberSeries numbers, PatientRegistry patients, DispensedForBilling dispensed,
          Facilities facilities, ApplicationEventPublisher events, Allocations allocations, CreditNotes creditNotes) {
        this.jdbc = jdbc; this.audit = audit; this.clock = clock; this.numbers = numbers; this.patients = patients; this.dispensed = dispensed;
        this.facilities = facilities; this.events = events; this.allocations = allocations; this.creditNotes = creditNotes;
    }

    @Transactional
    public Bill create(CurrentUser user, UUID branch, NewBill in) {
        Access.require(user, Permission.BILL_CREATE, branch);
        patients.clinicalFacts(user.tenantId(), in.patientId()).orElseThrow(() -> new UserError("patient-not-found", "That patient was not found."));
        TenantScope.apply(jdbc, user.tenantId());
        UUID id = Ids.newId();
        jdbc.sql("INSERT INTO bill (id, tenant_id, facility_id, patient_id, status, created_at, created_by, created_name) VALUES (?, ?, ?, ?, 'DRAFT', ?, ?, ?)")
            .params(id, user.tenantId(), branch, in.patientId(), now(), user.userId(), StaffNames.of(user)).update();
        return bill(user.tenantId(), id);
    }

    @Transactional
    public Bill addCharge(CurrentUser user, UUID branch, UUID id, AddCharge in) {
        Access.require(user, Permission.BILL_CREATE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        lockDraft(id, branch, in.version());
        ChargeItem c = jdbc.sql("SELECT * FROM charge_item WHERE id = ?").param(in.chargeItemId()).query((rs, n) -> new ChargeItem(rs.getObject("id", UUID.class),
                rs.getString("code"), rs.getString("name"), Kind.valueOf(rs.getString("kind")), rupees(rs.getLong("price_paise")),
                TaxCategory.valueOf(rs.getString("tax_category")), rs.getString("sac_code"), rs.getBoolean("active"), rs.getInt("version"))).optional()
            .orElseThrow(() -> new UserError("charge-not-found", "That charge was not found."));
        if (!c.active()) throw new UserError("charge-inactive", c.name() + " is switched off.");
        long price = Money.parse(c.price()).paise();
        long discount = in.discount() == null ? 0 : Money.parse(in.discount()).paise();
        if (discount > 0) Access.require(user, Permission.BILL_DISCOUNT, branch);
        if (discount > Math.multiplyExact(price, in.qty())) throw new UserError("discount-too-big", "The discount is more than the line.");
        long amount = BillMath.amount(in.qty(), price, discount);
        if (in.doctorId() != null && jdbc.sql("SELECT count(*) FROM doctor WHERE id = ? AND active").param(in.doctorId()).query(Long.class).single() == 0)
            throw new UserError("doctor-not-found", "That doctor was not found or is switched off.");
        insertLine(user.tenantId(), id, Source.CHARGE, c.id(), null, c.name(), c.sacCode(), in.qty(), price, discount, BillMath.line(amount, c.taxCategory().rate()));
        if (in.doctorId() != null)   // DEV-075: the doctor who earns this line (payout rules apply once the bill is paid)
            jdbc.sql("UPDATE bill_line SET doctor_id = ? WHERE bill_id = ? AND line_no = (SELECT max(line_no) FROM bill_line WHERE bill_id = ?)")
                .params(in.doctorId(), id, id).update();
        if (discount > 0) audit.record("billing.discount_given", "bill", id, branch, Map.of("charge", c.code(), "discount", in.discount()));
        return changed(user, id);
    }

    @Transactional
    public List<Unbilled> unbilled(CurrentUser user, UUID branch, UUID patientId) {
        Access.require(user, Permission.BILL_CREATE, branch);
        var lines = dispensed.forPatient(user.tenantId(), branch, patientId, clock.instant().minus(90, ChronoUnit.DAYS));
        TenantScope.apply(jdbc, user.tenantId());
        Set<UUID> billed = new HashSet<>(jdbc.sql("""
                SELECT dispensation_line_id FROM bill_line WHERE dispensation_line_id IS NOT NULL AND NOT removed AND NOT released""").query(UUID.class).list());
        return lines.stream().filter(l -> !billed.contains(l.dispensationLineId()))
            .map(l -> new Unbilled(l.dispensationLineId(), l.dispensationNumber(), l.dispensedAt(), l.itemName(), l.batchNo(), l.qty(), l.unit(),
                rupees(l.pricePaise()), l.gstRate().stripTrailingZeros().toPlainString())).toList();
    }

    @Transactional
    public Bill addDispensed(CurrentUser user, UUID branch, UUID id, AddDispensed in) {
        Access.require(user, Permission.BILL_CREATE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        UUID patient = lockDraft(id, branch, in.version());
        Map<UUID, DispensedForBilling.Line> mine = new HashMap<>();
        for (var l : dispensed.forPatient(user.tenantId(), branch, patient, clock.instant().minus(90, ChronoUnit.DAYS))) mine.put(l.dispensationLineId(), l);
        TenantScope.apply(jdbc, user.tenantId());
        for (UUID lineId : new LinkedHashSet<>(in.dispensationLineIds())) {
            var l = mine.get(lineId);
            if (l == null) throw new UserError("dispensed-not-found", "A medicine is not one given to this patient at this branch in the last 90 days.");
            String what = l.itemName() + " · " + l.batchNo() + " · " + l.qty() + " " + l.unit() + " (" + l.dispensationNumber() + ")";
            try {
                insertLine(user.tenantId(), id, Source.DISPENSE, null, lineId, what, l.hsnCode(), 1, l.pricePaise(), 0, BillMath.line(l.pricePaise(), l.gstRate()));
            } catch (DuplicateKeyException e) {
                throw new UserError("already-billed", l.itemName() + " (" + l.dispensationNumber() + ") is already on another bill.");
            }
        }
        return changed(user, id);
    }

    @Transactional
    public Bill removeLine(CurrentUser user, UUID branch, UUID id, UUID lineId, RemoveLine in) {
        Access.require(user, Permission.BILL_CREATE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        lockDraft(id, branch, in.version());
        int n = jdbc.sql("UPDATE bill_line SET removed = true WHERE id = ? AND bill_id = ? AND NOT removed").params(lineId, id).update();
        if (n == 0) throw new UserError("bill-line-not-found", "That line is not on this bill.");
        return changed(user, id);
    }

    @Transactional
    public Bill finalise(CurrentUser user, UUID branch, UUID id, Finalise in) {
        Access.require(user, Permission.BILL_CREATE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        UUID patient = lockDraft(id, branch, in.version());
        if (jdbc.sql("SELECT admission_id IS NOT NULL FROM bill WHERE id = ?").param(id).query(Boolean.class).single())
            throw new UserError("ipd-final-bill", "This is a stay's final bill; finalise it from the stay, where the payer's share is worked out.");
        return finaliseLocked(user, branch, id, patient).bill();
    }

    private record Finalised(Bill bill, Totals totals, UUID patient) {}

    /** Gives a locked draft its number and makes it final. */
    private Finalised finaliseLocked(CurrentUser user, UUID branch, UUID id, UUID patient) {
        Totals t = recompute(id);
        if (jdbc.sql("SELECT count(*) FROM bill_line WHERE bill_id = ? AND NOT removed").param(id).query(Long.class).single() == 0)
            throw new UserError("bill-empty", "Add at least one line before finalising.");
        numbers.ensure(user.tenantId(), branch, "bill", "B");
        String number = numbers.next(user.tenantId(), branch, "bill", today()).toString();
        TenantScope.apply(jdbc, user.tenantId());
        jdbc.sql("UPDATE bill SET status = 'FINAL', number = ?, finalised_at = ?, finalised_by = ?, finalised_name = ?, version = version + 1 WHERE id = ?")
            .params(number, now(), user.userId(), StaffNames.of(user), id).update();
        audit.record("billing.bill_finalised", "bill", id, branch, Map.of("number", number, "payable", rupees(t.payable())));
        events.publishEvent(new BillFinalised(user.tenantId(), branch, id, number, patient, t.payable()));
        return new Finalised(bill(user.tenantId(), id), t, patient);
    }

    /** DEV-043: a charge on a bill made offline, at the price and tax the patient was charged on the counter. */
    public record OfflineLine(UUID chargeItemId, String description, String sacCode, int qty, long unitPrice, long discount, BigDecimal taxRate) {}

    /**
     * DEV-043 (EC-56): a final bill made on an offline counter. Its number came from the device's own series
     * (bill:<code>, prefix B<code>) and was printed there; here the series gives the same number or the command is
     * refused (the device's commands arrive in order, so they match). Prices and tax are as charged on the counter.
     */
    @Transactional
    public Bill recordOffline(CurrentUser user, UUID branch, UUID billId, UUID patientId, List<OfflineLine> lines, String deviceCode,
                              String expectedNumber, java.time.LocalDate date, java.time.Instant at) {
        Access.require(user, Permission.BILL_CREATE, branch);
        if (lines.isEmpty()) throw new UserError("bill-empty", "An offline bill had no lines.");
        if (lines.stream().anyMatch(l -> l.discount() > 0)) Access.require(user, Permission.BILL_DISCOUNT, branch);
        patients.clinicalFacts(user.tenantId(), patientId).orElseThrow(() -> new UserError("patient-not-found", "That patient was not found."));
        TenantScope.apply(jdbc, user.tenantId());
        Timestamp when = Timestamp.from(at);
        jdbc.sql("INSERT INTO bill (id, tenant_id, facility_id, patient_id, status, created_at, created_by, created_name) VALUES (?, ?, ?, ?, 'DRAFT', ?, ?, ?)")
            .params(billId, user.tenantId(), branch, patientId, when, user.userId(), StaffNames.of(user)).update();
        for (var l : lines) {
            if (jdbc.sql("SELECT count(*) FROM charge_item WHERE id = ?").param(l.chargeItemId()).query(Long.class).single() == 0)
                throw new UserError("charge-not-found", "A charge on the offline bill is not in the charge list.");
            if (l.discount() > Math.multiplyExact(l.unitPrice(), l.qty())) throw new UserError("discount-too-big", "The discount is more than the line.");
            long amount = BillMath.amount(l.qty(), l.unitPrice(), l.discount());
            insertLine(user.tenantId(), billId, Source.CHARGE, l.chargeItemId(), null, l.description(), l.sacCode(), l.qty(), l.unitPrice(), l.discount(),
                BillMath.line(amount, l.taxRate()));
        }
        Totals t = recompute(billId);
        String series = "bill:" + deviceCode;
        numbers.ensure(user.tenantId(), branch, series, "B" + deviceCode);
        String number = numbers.next(user.tenantId(), branch, series, date).toString();
        if (!number.equals(expectedNumber))
            throw new UserError("offline-number-mismatch", "The counter printed bill " + expectedNumber + " but its series is at " + number + ".");
        TenantScope.apply(jdbc, user.tenantId());
        jdbc.sql("UPDATE bill SET status = 'FINAL', number = ?, finalised_at = ?, finalised_by = ?, finalised_name = ?, version = version + 1 WHERE id = ?")
            .params(number, when, user.userId(), StaffNames.of(user), billId).update();
        audit.record("billing.bill_finalised", "bill", billId, branch, Map.of("number", number, "payable", rupees(t.payable()), "offline", true));
        events.publishEvent(new BillFinalised(user.tenantId(), branch, billId, number, patientId, t.payable()));
        return bill(user.tenantId(), billId);
    }

    @Transactional
    public Bill cancel(CurrentUser user, UUID branch, UUID id, CancelBill in) {
        Access.require(user, Permission.BILL_CANCEL, branch);
        TenantScope.apply(jdbc, user.tenantId());
        allocations.lockPatient(branch, head(id, branch, false).patient());   // EC-43: the patient's balance, then the bill
        var b = head(id, branch, true);
        if (!b.status().equals("FINAL")) throw new UserError("bill-not-final", "Only a final bill can be cancelled; change a draft instead.");
        if (b.version() != in.version()) throw new UserError("bill-changed", "This bill was changed. Reload and try again.");
        if (jdbc.sql("SELECT count(*) FROM payment WHERE bill_id = ? AND status = 'PENDING'").param(id).query(Long.class).single() > 0)
            throw new UserError("upi-pending", "A UPI payment is waiting on this bill. Check it, or stop it, first.");
        creditNotes.cancelBill(user, branch, id, in.reason().strip());   // a CANCEL credit note; paid money to the balance
        jdbc.sql("UPDATE bill SET status = 'CANCELLED', cancelled_at = ?, cancelled_by = ?, cancelled_name = ?, cancel_reason = ?, version = version + 1 WHERE id = ?")
            .params(now(), user.userId(), StaffNames.of(user), in.reason().strip(), id).update();
        jdbc.sql("UPDATE bill_line SET released = true WHERE bill_id = ?").param(id).update();
        audit.record("billing.bill_cancelled", "bill", id, branch, Map.of("number", b.number(), "reason", in.reason().strip()));
        return bill(user.tenantId(), id);
    }

    @Transactional
    public Bill get(CurrentUser user, UUID branch, UUID id) {
        requireRead(user, branch);
        TenantScope.apply(jdbc, user.tenantId());
        head(id, branch, false);
        return bill(user.tenantId(), id);
    }

    @Transactional
    public List<Bill> list(CurrentUser user, UUID branch, UUID patientId) {
        requireRead(user, branch);
        TenantScope.apply(jdbc, user.tenantId());
        var ids = jdbc.sql("SELECT id FROM bill WHERE facility_id = ? AND (?::uuid IS NULL OR patient_id = ?) ORDER BY created_at DESC LIMIT 50")
            .params(branch, patientId, patientId).query(UUID.class).list();
        return ids.stream().map(i -> bill(user.tenantId(), i)).toList();
    }

    /** The bill as a page to print (a GST invoice for taxable lines, a bill of supply for exempt ones), every value escaped. */
    @Transactional
    public String page(CurrentUser user, UUID branch, UUID id) {
        Bill b = get(user, branch, id);
        var h = facilities.header(user.tenantId(), branch).orElse(new Facilities.Header("", "", ""));
        boolean taxable = b.taxSummary().stream().anyMatch(r -> new BigDecimal(r.rate()).signum() > 0);
        String title = b.status() == Status.DRAFT ? "Draft bill (not a tax invoice)" : taxable ? "Tax invoice / Bill of supply" : "Bill of supply";
        StringBuilder s = new StringBuilder("""
            <!DOCTYPE html><html lang="en"><head><meta charset="utf-8"><title>%s</title><style>
            @page { size: A5; margin: 8mm; } body { font-family: 'Noto Sans', Arial, sans-serif; font-size: 9pt; }
            table { border-collapse: collapse; width: 100%%; margin-top: 4px; } th, td { border-bottom: 1px solid #aaa; padding: 2px 3px; text-align: left; }
            .r { text-align: right; } h1 { font-size: 12pt; margin: 0; } .cancel { color: #b00; font-weight: bold; }
            </style></head><body><h1>%s</h1><p>%s, %s<br><b>%s</b>%s · %s<br>Patient: %s%s</p>
            """.formatted(esc(b.number() == null ? "Draft bill" : b.number()), esc(h.hospital()), esc(h.branch()), esc(h.city()), esc(title),
                b.number() == null ? "" : " " + esc(b.number()), LocalDate.ofInstant(b.finalisedAt() == null ? b.createdAt() : b.finalisedAt(), IstClock.IST),
                esc(b.patientName()), b.patientNumber() == null ? "" : " (" + esc(b.patientNumber()) + ")"));
        if (b.status() == Status.CANCELLED) s.append("<p class=\"cancel\">CANCELLED: ").append(esc(b.cancelReason() == null ? "" : b.cancelReason())).append("</p>");
        TenantScope.apply(jdbc, user.tenantId());
        for (String cn : jdbc.sql("SELECT number || ' (₹' || to_char(amount_paise / 100.0, 'FM9999999990.00') || ')' FROM bill_credit_note WHERE bill_id = ? AND status = 'APPROVED' ORDER BY decided_at")
                .param(b.id()).query(String.class).list())
            s.append("<p class=\"cancel\">Credit note ").append(esc(cn)).append("</p>");   // DEV-042: the bill stays as issued; credit notes are listed
        s.append("<table><thead><tr><th>Item</th><th>HSN/SAC</th><th class=\"r\">Qty</th><th class=\"r\">Rate ₹</th><th class=\"r\">Disc ₹</th><th class=\"r\">GST %</th><th class=\"r\">Amount ₹</th></tr></thead><tbody>\n");
        for (BillLine l : b.lines())
            s.append("<tr><td>").append(esc(l.description())).append("</td><td>").append(l.hsnSac() == null ? "" : esc(l.hsnSac())).append("</td><td class=\"r\">")
                .append(l.qty()).append("</td><td class=\"r\">").append(l.unitPrice()).append("</td><td class=\"r\">").append(l.discount()).append("</td><td class=\"r\">")
                .append(l.taxRate()).append("</td><td class=\"r\">").append(l.amount()).append("</td></tr>\n");
        s.append("</tbody></table><table><thead><tr><th>GST %</th><th class=\"r\">Taxable ₹</th><th class=\"r\">CGST ₹</th><th class=\"r\">SGST ₹</th><th class=\"r\">Amount ₹</th></tr></thead><tbody>\n");
        for (TaxRow r : b.taxSummary())
            s.append("<tr><td>").append(r.rate()).append("</td><td class=\"r\">").append(r.taxable()).append("</td><td class=\"r\">").append(r.cgst())
                .append("</td><td class=\"r\">").append(r.sgst()).append("</td><td class=\"r\">").append(r.amount()).append("</td></tr>\n");
        s.append("</tbody></table><p class=\"r\">Total ₹").append(b.total()).append("<br>Round off ₹").append(b.roundOff()).append("<br><b>Payable ₹").append(b.payable())
            .append("</b>");
        if (b.payerShare() != null)   // DEV-060: the payer's share and the patient's
            s.append("<br>").append(esc(b.payerShare().payerName())).append(" pays ₹").append(b.payerShare().amount()).append(" (approved ₹")
                .append(b.payerShare().approved()).append(")<br><b>Patient pays ₹").append(b.payerShare().patientShare()).append("</b>");
        s.append("</p><p>Prices include GST. ").append(esc(b.finalisedName() == null ? b.createdName() : b.finalisedName())).append("</p></body></html>\n");
        return s.toString();
    }

    // ---------------------------------------------------------------- DEV-060: a stay's final bill

    /** A line of a stay's final bill, GST included. */
    public record IpdLine(String description, String hsnSac, int qty, long unitPricePaise, BigDecimal taxRate) {}

    /** The payer's latest approval, when the stay has one. */
    public record PayerTerms(UUID payerId, String payerName, UUID decisionId, long approvedPaise) {}

    /** The stay's bill that is not cancelled, if any. */
    public Optional<Bill> forStay(UUID tenant, UUID admissionId) {
        TenantScope.apply(jdbc, tenant);
        return jdbc.sql("SELECT id FROM bill WHERE admission_id = ? AND status <> 'CANCELLED'").param(admissionId).query(UUID.class).optional()
            .map(id -> bill(tenant, id));
    }

    /**
     * Makes or refreshes the draft final bill of a stay with these IPD lines; lines added by hand stay, and if the IPD
     * lines are unchanged the draft is left as it is (so marks on lines stay). A final bill is returned unchanged.
     */
    @Transactional
    public Bill ipdDraft(CurrentUser user, UUID branch, UUID patientId, UUID admissionId, List<IpdLine> ipdLines) {
        Access.require(user, Permission.BILL_CREATE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        record Open(UUID id, String status) {}
        var existing = jdbc.sql("SELECT id, status FROM bill WHERE admission_id = ? AND status <> 'CANCELLED' FOR UPDATE").param(admissionId)
            .query((rs, n) -> new Open(rs.getObject(1, UUID.class), rs.getString(2))).optional();
        UUID id;
        if (existing.isPresent()) {
            id = existing.get().id();
            if (existing.get().status().equals("FINAL")) return bill(user.tenantId(), id);
            record Have(String d, String h, int q, long u, BigDecimal r) {}
            var have = jdbc.sql("SELECT description, hsn_sac, qty, unit_price_paise, tax_rate FROM bill_line WHERE bill_id = ? AND source = 'IPD' AND NOT removed ORDER BY line_no")
                .param(id).query((rs, n) -> new Have(rs.getString(1), rs.getString(2), rs.getInt(3), rs.getLong(4), rs.getBigDecimal(5).stripTrailingZeros())).list();
            var want = ipdLines.stream().map(l -> new Have(cut(l.description()), l.hsnSac(), l.qty(), l.unitPricePaise(), l.taxRate().stripTrailingZeros())).toList();
            if (have.equals(want)) return bill(user.tenantId(), id);
            jdbc.sql("UPDATE bill_line SET removed = true WHERE bill_id = ? AND source = 'IPD' AND NOT removed").param(id).update();
        } else {
            id = Ids.newId();
            try {
                jdbc.sql("""
                        INSERT INTO bill (id, tenant_id, facility_id, patient_id, status, created_at, created_by, created_name, admission_id)
                        VALUES (?, ?, ?, ?, 'DRAFT', ?, ?, ?, ?)""")
                    .params(id, user.tenantId(), branch, patientId, now(), user.userId(), StaffNames.of(user), admissionId).update();
            } catch (DuplicateKeyException e) {
                throw new UserError("bill-changed", "The final bill was just started by someone else. Reload and try again.");
            }
            audit.record("billing.final_bill_started", "bill", id, branch, Map.of("admission", admissionId.toString()));
        }
        for (IpdLine l : ipdLines) {
            long amount = BillMath.amount(l.qty(), l.unitPricePaise(), 0);
            insertLine(user.tenantId(), id, Source.IPD, null, null, cut(l.description()), l.hsnSac(), l.qty(), l.unitPricePaise(), 0, BillMath.line(amount, l.taxRate()));
        }
        return changed(user, id);
    }

    private static String cut(String d) { return d.length() > 200 ? d.substring(0, 200) : d; }

    /** Marks a line of a draft as the patient's alone (the payer does not pay it), or clears the mark. */
    @Transactional
    public Bill setPatientOnly(CurrentUser user, UUID branch, UUID id, UUID lineId, boolean patientOnly, int version) {
        Access.require(user, Permission.BILL_CREATE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        lockDraft(id, branch, version);
        if (jdbc.sql("UPDATE bill_line SET patient_only = ? WHERE id = ? AND bill_id = ? AND NOT removed").params(patientOnly, lineId, id).update() == 0)
            throw new UserError("line-not-found", "That line is not on this bill.");
        audit.record("billing.line_patient_only", "bill", id, branch, Map.of("line", lineId.toString(), "patient_only", patientOnly));
        return changed(user, id);
    }

    /** What the payer would pay on this bill now ({@link BillMath#payerShare}), in paise. Needs the tenant scope. */
    public long payerShareNow(UUID id, PayerTerms terms) {
        if (terms == null) return 0;
        long payable = jdbc.sql("SELECT payable_paise FROM bill WHERE id = ?").param(id).query(Long.class).single();
        return BillMath.payerShare(payable, patientOnly(id), terms.approvedPaise());
    }

    private long patientOnly(UUID id) {
        return jdbc.sql("SELECT coalesce(sum(amount_paise), 0) FROM bill_line WHERE bill_id = ? AND NOT removed AND patient_only").param(id).query(Long.class).single();
    }

    /**
     * Finalises a stay's final bill (handbook 9at): numbers it, writes the payer's share once (the approved amount at
     * most, never the patient-only lines), then spends the patient's balance (their deposits) on the patient's share,
     * under the balance lock. {@code expectedPayerPaise} is the share the screen showed; if the approval or the bill
     * moved since, nothing is done.
     */
    @Transactional
    public Bill finaliseIpd(CurrentUser user, UUID branch, UUID id, int version, PayerTerms terms, long expectedPayerPaise) {
        Access.require(user, Permission.BILL_CREATE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        UUID patient = lockDraft(id, branch, version);
        recompute(id);
        long share = payerShareNow(id, terms);
        if (share != expectedPayerPaise)
            throw new UserError("split-changed", "The payer's share is now ₹" + rupees(share) + ". Check the bill again before finalising.");
        Finalised f = finaliseLocked(user, branch, id, patient);
        TenantScope.apply(jdbc, user.tenantId());
        if (terms != null) {
            jdbc.sql("""
                    INSERT INTO bill_payer_share (bill_id, tenant_id, payer_id, payer_name, preauth_decision_id, approved_paise, patient_only_paise, amount_paise,
                                                  created_at, created_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(id, user.tenantId(), terms.payerId(), terms.payerName(), terms.decisionId(), terms.approvedPaise(), patientOnly(id), share, now(),
                    user.userId()).update();
            audit.record("billing.payer_share", "bill", id, branch, Map.of("payer", terms.payerName(), "approved", rupees(terms.approvedPaise()),
                "payer_pays", rupees(share), "patient_pays", rupees(f.totals().payable() - share)));
        }
        allocations.lockPatient(branch, patient);
        long due = Math.max(0, allocations.net(id, f.totals().payable()) - allocations.onBill(id));
        long take = Math.min(allocations.balance(branch, patient), due);
        if (take > 0) {
            allocations.fromBalance(user.tenantId(), branch, patient, Allocations.Target.bill(id), take, "BALANCE", user.userId());
            audit.record("billing.balance_settled", "patient", patient, branch, Map.of("amount", rupees(take), "bill", f.bill().number()));
        }
        return bill(user.tenantId(), id);
    }

    /**
     * DEV-073 (9ax): the payer did not pay this much of its share; the patient owes it on the same final bill (the bill
     * is not changed: {@code Allocations.net} adds it). Called by the claim tracker in its transaction; needs the tenant scope.
     */
    public void moveToPatient(UUID tenant, UUID billId, UUID claimEventId, long amountPaise, String by) {
        long share = jdbc.sql("SELECT coalesce((SELECT amount_paise FROM bill_payer_share WHERE bill_id = ?), 0)").param(billId).query(Long.class).single();
        long moved = jdbc.sql("SELECT coalesce(sum(amount_paise), 0) FROM bill_payer_shortfall WHERE bill_id = ?").param(billId).query(Long.class).single();
        if (amountPaise <= 0 || moved + amountPaise > share) throw new UserError("shortfall-too-much", "That is more than the payer's share still open on the bill.");
        jdbc.sql("INSERT INTO bill_payer_shortfall (id, tenant_id, bill_id, claim_event_id, amount_paise, created_at, created_by) VALUES (?, ?, ?, ?, ?, ?, ?)")
            .params(Ids.newId(), tenant, billId, claimEventId, amountPaise, now(), by).update();
    }

    // ---------------------------------------------------------------- helpers

    private record Head(String status, String number, int version, UUID patient) {}

    private Head head(UUID id, UUID branch, boolean lock) {
        return jdbc.sql("SELECT status, number, version, patient_id, facility_id FROM bill WHERE id = ?" + (lock ? " FOR UPDATE" : "")).param(id)
            .query((rs, n) -> rs.getObject(5, UUID.class).equals(branch) ? new Head(rs.getString(1), rs.getString(2), rs.getInt(3), rs.getObject(4, UUID.class)) : null)
            .optional().filter(Objects::nonNull).orElseThrow(() -> new UserError("bill-not-found", "That bill was not found at this branch."));
    }

    /** Locks a draft and checks the version the screen read; returns the patient. */
    private UUID lockDraft(UUID id, UUID branch, int version) {
        Head h = head(id, branch, true);
        if (!h.status().equals("DRAFT")) throw new UserError("bill-not-draft", "This bill is " + h.status().toLowerCase(Locale.ROOT) + " and cannot change.");
        if (h.version() != version) throw new UserError("bill-changed", "This bill was changed. Reload and try again.");
        return h.patient();
    }

    private void insertLine(UUID tenant, UUID bill, Source source, UUID chargeId, UUID dispLineId, String description, String hsn, int qty, long unitPrice,
                            long discount, BillMath.Line m) {
        int lineNo = jdbc.sql("SELECT coalesce(max(line_no), 0) + 1 FROM bill_line WHERE bill_id = ?").param(bill).query(Integer.class).single();
        jdbc.sql("""
            INSERT INTO bill_line (id, tenant_id, bill_id, line_no, source, charge_item_id, dispensation_line_id, description, hsn_sac, qty, unit_price_paise,
                                   discount_paise, amount_paise, tax_rate, taxable_paise, cgst_paise, sgst_paise) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
            .params(Ids.newId(), tenant, bill, lineNo, source.name(), chargeId, dispLineId, description.length() > 200 ? description.substring(0, 200) : description,
                hsn, qty, unitPrice, discount, m.amount(), m.rate(), m.taxable(), m.cgst(), m.sgst()).update();
    }

    private record Totals(long total, long roundOff, long payable) {}

    private Totals recompute(UUID id) {
        var lines = jdbc.sql("SELECT amount_paise, taxable_paise, cgst_paise, sgst_paise, tax_rate FROM bill_line WHERE bill_id = ? AND NOT removed").param(id)
            .query((rs, n) -> new BillMath.Line(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getBigDecimal(5))).list();
        var t = BillMath.totals(lines);
        jdbc.sql("UPDATE bill SET total_paise = ?, round_off_paise = ?, payable_paise = ? WHERE id = ?").params(t.total(), t.roundOff(), t.payable(), id).update();
        return new Totals(t.total(), t.roundOff(), t.payable());
    }

    private Bill changed(CurrentUser user, UUID id) {
        recompute(id);
        jdbc.sql("UPDATE bill SET version = version + 1 WHERE id = ?").param(id).update();
        return bill(user.tenantId(), id);
    }

    private Bill bill(UUID tenant, UUID id) {
        TenantScope.apply(jdbc, tenant);
        List<BillMath.Line> maths = new ArrayList<>();
        var lines = jdbc.sql("SELECT l.*, d.full_name AS doctor_name FROM bill_line l LEFT JOIN doctor d ON d.id = l.doctor_id WHERE l.bill_id = ? AND NOT l.removed ORDER BY l.line_no").param(id)
            .query((rs, n) -> {
                BigDecimal rate = rs.getBigDecimal("tax_rate");
                maths.add(new BillMath.Line(rs.getLong("amount_paise"), rs.getLong("taxable_paise"), rs.getLong("cgst_paise"), rs.getLong("sgst_paise"), rate));
                return new BillLine(rs.getObject("id", UUID.class), rs.getInt("line_no"), Source.valueOf(rs.getString("source")),
                    rs.getObject("charge_item_id", UUID.class), rs.getObject("dispensation_line_id", UUID.class), rs.getString("description"), rs.getString("hsn_sac"),
                    rs.getInt("qty"), rupees(rs.getLong("unit_price_paise")), rupees(rs.getLong("discount_paise")), rupees(rs.getLong("amount_paise")),
                    rate.stripTrailingZeros().toPlainString(), rupees(rs.getLong("taxable_paise")), rupees(rs.getLong("cgst_paise")), rupees(rs.getLong("sgst_paise")),
                    rs.getBoolean("patient_only"), rs.getObject("doctor_id", UUID.class), rs.getString("doctor_name"));
            }).list();
        var t = BillMath.totals(maths);
        var summary = t.summary().stream().map(r -> new TaxRow(r.rate().toPlainString(), rupees(r.taxable()), rupees(r.cgst()), rupees(r.sgst()), rupees(r.amount()))).toList();
        record H(UUID patient, String status, String number, long total, long ro, long payable, Instant created, String createdName, Instant fin, String finName,
                 Instant can, String canName, String reason, int version, UUID admission) {}
        H h = jdbc.sql("SELECT * FROM bill WHERE id = ?").param(id).query((rs, n) -> new H(rs.getObject("patient_id", UUID.class), rs.getString("status"),
            rs.getString("number"), rs.getLong("total_paise"), rs.getLong("round_off_paise"), rs.getLong("payable_paise"), rs.getTimestamp("created_at").toInstant(),
            rs.getString("created_name"), ts(rs.getTimestamp("finalised_at")), rs.getString("finalised_name"), ts(rs.getTimestamp("cancelled_at")),
            rs.getString("cancelled_name"), rs.getString("cancel_reason"), rs.getInt("version"), rs.getObject("admission_id", UUID.class))).single();
        PayerShare share = jdbc.sql("SELECT * FROM bill_payer_share WHERE bill_id = ?").param(id)
            .query((rs, n) -> new PayerShare(rs.getObject("payer_id", UUID.class), rs.getString("payer_name"), rupees(rs.getLong("approved_paise")),
                rupees(rs.getLong("patient_only_paise")), rupees(rs.getLong("amount_paise")), rupees(h.payable() - rs.getLong("amount_paise")))).optional().orElse(null);
        var facts = patients.clinicalFacts(tenant, h.patient()).orElse(null);
        TenantScope.apply(jdbc, tenant);
        return new Bill(id, h.patient(), facts == null ? "" : facts.fullName(), facts == null ? null : facts.number(), Status.valueOf(h.status()), h.number(),
            lines, summary, rupees(h.total()), signedRupees(h.ro()), rupees(h.payable()), h.created(), h.createdName(), h.fin(), h.finName(), h.can(), h.canName(),
            h.reason(), h.version(), h.admission(), share);
    }

    static String rupees(long paise) { return BigDecimal.valueOf(paise, 2).toPlainString(); }
    static String signedRupees(long paise) { return paise > 0 ? "+" + rupees(paise) : rupees(paise); }
    private static Instant ts(Timestamp t) { return t == null ? null : t.toInstant(); }
    private static String esc(String s) { return HtmlUtils.htmlEscape(s, "UTF-8"); }
    private Timestamp now() { return Timestamp.from(clock.instant()); }
    private LocalDate today() { return new IstClock(clock).today(); }

    private static void requireRead(CurrentUser user, UUID branch) {
        if (!Access.can(user, Permission.BILL_CREATE, branch) && !Access.can(user, Permission.PAYMENT_COLLECT, branch)) Access.require(user, Permission.BILL_CANCEL, branch);
    }
}
