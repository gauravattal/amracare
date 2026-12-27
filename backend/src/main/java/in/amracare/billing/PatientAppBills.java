package in.amracare.billing;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * DEV-090: a patient's bills for the patient app. The caller (patientapp) has checked that the verified phone may
 * open the record and has applied the tenant in its transaction. Final and cancelled bills only, never drafts.
 */
@Service
public class PatientAppBills {
    public record Line(String description, int qty, String amount) {}
    public record Paid(String number, String method, String amount, Instant paidAt, String status) {}
    public record AppBill(UUID id, String number, String status, Instant finalisedAt, String hospitalBranch, String payable, String credited, String paid, String due,
                          boolean upiWaiting) {}
    public record AppBillDetail(AppBill bill, List<Line> lines, List<Paid> payments) {}

    private final JdbcClient jdbc;
    private final Allocations allocations;

    PatientAppBills(JdbcClient jdbc, Allocations allocations) { this.jdbc = jdbc; this.allocations = allocations; }

    public List<AppBill> bills(UUID patient) {
        return jdbc.sql("""
                SELECT b.id FROM bill b WHERE b.patient_id = ? AND b.status IN ('FINAL', 'CANCELLED') ORDER BY b.finalised_at DESC LIMIT 100""")
            .param(patient).query(UUID.class).list().stream().map(this::view).toList();
    }

    public Optional<AppBillDetail> bill(UUID patient, UUID billId) {
        if (jdbc.sql("SELECT count(*) FROM bill WHERE id = ? AND patient_id = ? AND status IN ('FINAL', 'CANCELLED')").params(billId, patient).query(Long.class).single() == 0)
            return Optional.empty();
        var lines = jdbc.sql("SELECT description, qty, amount_paise FROM bill_line WHERE bill_id = ? AND NOT removed ORDER BY line_no").param(billId)
            .query((rs, n) -> new Line(rs.getString(1), rs.getInt(2), Bills.rupees(rs.getLong(3)))).list();
        var paid = jdbc.sql("""
                SELECT p.number, p.method, coalesce(a.here, p.amount_paise), p.paid_at, p.status FROM payment p
                  LEFT JOIN (SELECT payment_id, sum(amount_paise) AS here FROM payment_allocation WHERE bill_id = ? GROUP BY 1) a ON a.payment_id = p.id
                 WHERE (p.bill_id = ? OR a.payment_id IS NOT NULL) AND p.status IN ('PAID', 'PENDING') ORDER BY p.created_at""").params(billId, billId)
            .query((rs, n) -> new Paid(rs.getString(1), rs.getString(2), Bills.rupees(rs.getLong(3)), rs.getTimestamp(4) == null ? null : rs.getTimestamp(4).toInstant(),
                rs.getString(5))).list();
        return Optional.of(new AppBillDetail(view(billId), lines, paid));
    }

    private AppBill view(UUID id) {
        record B(String number, String status, Instant at, long payable, String where) {}
        var b = jdbc.sql("""
                SELECT b.number, b.status, b.finalised_at, b.payable_paise, t.name || ', ' || f.name FROM bill b JOIN facility f ON f.id = b.facility_id JOIN tenant t ON t.id = b.tenant_id
                 WHERE b.id = ?""").param(id)
            .query((rs, n) -> new B(rs.getString(1), rs.getString(2), rs.getTimestamp(3).toInstant(), rs.getLong(4), rs.getString(5))).single();
        long net = allocations.net(id, b.payable());
        long paid = allocations.onBill(id);
        long due = b.status().equals("FINAL") ? Math.max(0, net - paid) : 0;
        boolean waiting = jdbc.sql("SELECT count(*) FROM payment WHERE bill_id = ? AND status = 'PENDING'").param(id).query(Long.class).single() > 0;
        return new AppBill(id, b.number(), b.status(), b.at(), b.where(), Bills.rupees(b.payable()), Bills.rupees(b.payable() - net), Bills.rupees(paid),
            Bills.rupees(due), waiting);
    }
}
