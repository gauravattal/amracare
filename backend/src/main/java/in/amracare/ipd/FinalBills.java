package in.amracare.ipd;

import in.amracare.billing.BillingDtos;
import in.amracare.billing.BillingDtos.TaxCategory;
import in.amracare.billing.Bills;
import in.amracare.billing.PatientMoney;
import in.amracare.claims.Preauths;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.ipd.FinalBillDtos.*;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.*;

/**
 * DEV-060 a stay's final bill (handbook 9at). After discharge the desk (BILL_CREATE) makes the draft from the stay's
 * charges ({@link FinalBillLines}); it may add other charges to it in billing and mark lines as the patient's alone.
 * The payer's share is the latest pre-authorisation approval at most ({@code BillMath.payerShare}); finalising writes
 * it once and spends the patient's deposits on the rest. While a pre-authorisation waits for an answer the bill is not
 * finalised.
 */
@Service
public class FinalBills {
    private final JdbcClient jdbc;
    private final Bills bills;
    private final Preauths preauths;
    private final Packages packages;
    private final PatientMoney money;
    private final java.time.Clock clock;

    FinalBills(JdbcClient jdbc, Bills bills, Preauths preauths, Packages packages, PatientMoney money, java.time.Clock clock) {
        this.jdbc = jdbc; this.bills = bills; this.preauths = preauths; this.packages = packages; this.money = money; this.clock = clock;
    }

    record Stay(UUID id, UUID facility, String number, UUID patientId, String patientName, String status) {}

    private Stay stay(UUID admissionId, UUID branch, boolean lock) {
        return jdbc.sql("""
                SELECT a.id, a.facility_id, a.number, a.patient_id, p.full_name, a.status FROM admission a JOIN patient p ON p.id = a.patient_id
                 WHERE a.id = ? AND a.facility_id = ?""" + (lock ? " FOR UPDATE OF a" : "")).params(admissionId, branch)
            .query((rs, n) -> new Stay(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getObject(4, UUID.class), rs.getString(5),
                rs.getString(6))).optional()
            .orElseThrow(() -> new UserError("admission-not-found", "That admission was not found at this branch."));
    }

    @Transactional(readOnly = true)
    public FinalBill get(CurrentUser user, UUID branch, UUID admissionId) {
        Access.require(user, Permission.BILL_CREATE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return view(user, stay(admissionId, branch, false));
    }

    /** Makes the draft final bill from the stay's charges, or refreshes its stay lines. Only after discharge. */
    @Transactional
    public FinalBill draft(CurrentUser user, UUID branch, UUID admissionId) {
        Access.require(user, Permission.BILL_CREATE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        Stay s = stay(admissionId, branch, true);
        if (!s.status().equals("DISCHARGED"))
            throw new UserError("not-discharged", "Sign the discharge first; the final bill is made after it, when the stay's charges are complete.");
        bills.ipdDraft(user, branch, s.patientId(), s.id(), lines(s.id()));
        TenantScope.apply(jdbc, user.tenantId());
        return view(user, s);
    }

    @Transactional
    public FinalBill patientOnly(CurrentUser user, UUID branch, UUID admissionId, UUID lineId, PatientOnly in) {
        Access.require(user, Permission.BILL_CREATE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        Stay s = stay(admissionId, branch, false);
        var bill = bills.forStay(user.tenantId(), s.id()).orElseThrow(() -> new UserError("no-final-bill", "Make the final bill first."));
        bills.setPatientOnly(user, branch, bill.id(), lineId, in.patientOnly(), in.version());
        TenantScope.apply(jdbc, user.tenantId());
        return view(user, s);
    }

    @Transactional
    public FinalBill finalise(CurrentUser user, UUID branch, UUID admissionId, Finalise in) {
        Access.require(user, Permission.BILL_CREATE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        Stay s = stay(admissionId, branch, true);
        var bill = bills.forStay(user.tenantId(), s.id()).orElseThrow(() -> new UserError("no-final-bill", "Make the final bill first."));
        TenantScope.apply(jdbc, user.tenantId());
        var p = preauths.get(user, branch, s.id());
        if (p.isPresent() && p.get().decisions().isEmpty())
            throw new UserError("preauth-waiting", "The payer has not answered the pre-authorisation yet. Record its answer before finalising.");
        var terms = terms(s.id());
        long expected = new BigDecimal(in.payerShare()).movePointRight(2).longValueExact();
        bills.finaliseIpd(user, branch, bill.id(), in.version(), terms, expected);
        TenantScope.apply(jdbc, user.tenantId());
        return view(user, s);
    }

    /** Discharged stays at the branch (the last 90 days) whose final bill is not finalised, oldest first. */
    @Transactional(readOnly = true)
    public List<Pending> waiting(CurrentUser user, UUID branch) {
        Access.require(user, Permission.BILL_CREATE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return jdbc.sql("""
                SELECT a.id, a.number, a.patient_id, p.full_name, a.discharged_at, b.status AS bill
                  FROM admission a JOIN patient p ON p.id = a.patient_id
                  LEFT JOIN bill b ON b.admission_id = a.id AND b.status <> 'CANCELLED'
                 WHERE a.facility_id = ? AND a.status = 'DISCHARGED' AND a.discharged_at > ? AND (b.id IS NULL OR b.status = 'DRAFT')
                 ORDER BY a.discharged_at, a.id""").params(branch, java.sql.Timestamp.from(clock.instant().minus(java.time.Duration.ofDays(90))))
            .query((rs, n) -> new Pending(rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, UUID.class), rs.getString(4),
                rs.getTimestamp(5).toInstant(), rs.getString(6) == null ? Waiting.NONE : Waiting.DRAFT)).list();
    }

    // ---------------------------------------------------------------- helpers

    private Bills.PayerTerms terms(UUID admissionId) {
        return preauths.approval(admissionId).map(a -> new Bills.PayerTerms(a.payerId(), a.payerName(), a.decisionId(), a.approvedPaise())).orElse(null);
    }

    private FinalBill view(CurrentUser user, Stay s) {
        var bill = bills.forStay(user.tenantId(), s.id()).orElse(null);
        TenantScope.apply(jdbc, user.tenantId());
        var p = preauths.get(user, s.facility(), s.id()).orElse(null);
        boolean waiting = p != null && p.decisions().isEmpty();
        boolean rejected = p != null && !waiting && p.decisions().getLast().status() == in.amracare.claims.ClaimDtos.DecisionStatus.REJECTED;
        var terms = terms(s.id());
        Payer payer = terms == null ? null : new Payer(terms.payerId(), terms.payerName(), p.policyNumber(), p.approved(), p.decisions().getLast().reference());
        long held = money.balance(s.facility(), s.patientId());
        long total = 0, payerShare = 0, patientDue = 0, left = held;
        if (bill != null) {
            total = paise(bill.payable());
            if (bill.status() == BillingDtos.Status.FINAL) {
                payerShare = bill.payerShare() == null ? 0 : paise(bill.payerShare().amount());
                patientDue = money.dueOnBill(bill.id(), total);
            } else {
                payerShare = bills.payerShareNow(bill.id(), terms);
                long patient = total - payerShare;
                patientDue = Math.max(0, patient - held);
                left = Math.max(0, held - patient);
            }
        }
        return new FinalBill(s.id(), s.number(), s.patientName(), s.status().equals("DISCHARGED"), bill, payer, waiting, rejected, Beds.rupees(total),
            Beds.rupees(payerShare), Beds.rupees(total - payerShare), Beds.rupees(held), Beds.rupees(patientDue), Beds.rupees(left));
    }

    private static long paise(String rupees) { return new BigDecimal(rupees).movePointRight(2).longValueExact(); }

    /** The final bill's stay lines from the live charges (not reversed) and the package, if any. Needs the tenant scope. */
    List<Bills.IpdLine> lines(UUID admissionId) {
        var charges = jdbc.sql("""
                SELECT c.id, c.kind, coalesce(bc.name, si.name, c.description) AS grp, coalesce(c.bed_class_id, c.stock_item_id) AS gk, c.qty_units, c.amount_paise,
                       c.gst_rate, c.hsn_sac
                  FROM ipd_charge c LEFT JOIN bed_class bc ON bc.id = c.bed_class_id LEFT JOIN stock_item si ON si.id = c.stock_item_id
                 WHERE c.admission_id = ? AND c.reverses IS NULL AND NOT EXISTS (SELECT 1 FROM ipd_charge r WHERE r.reverses = c.id)
                 ORDER BY c.kind DESC, c.bed_day NULLS LAST, c.charged_at, c.id""").param(admissionId)
            .query((rs, n) -> new FinalBillLines.Charge(rs.getObject(1, UUID.class), ChargeDtos.ChargeKind.valueOf(rs.getString(2)), rs.getString(3),
                rs.getObject(4, UUID.class), rs.getLong(5), rs.getLong(6), rs.getBigDecimal(7), rs.getString(8))).list();
        var stay = packages.onStay(admissionId);
        if (stay.isEmpty()) return FinalBillLines.without(charges);
        var terms = jdbc.sql("SELECT name, price_paise, tax_category, sac_code FROM admission_package WHERE admission_id = ? AND ended_at IS NULL").param(admissionId)
            .query((rs, n) -> new FinalBillLines.PackageTerms(rs.getString(1), rs.getLong(2), TaxCategory.valueOf(rs.getString(3)).rate(), rs.getString(4))).single();
        Map<UUID, Long> outside = new HashMap<>();
        for (var o : stay.get().lines()) if (!o.absorbed()) outside.put(o.chargeId(), Packages.paise(o.outside()));
        return FinalBillLines.with(terms, charges, outside);
    }
}
