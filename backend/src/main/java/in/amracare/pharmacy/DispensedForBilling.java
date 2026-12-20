package in.amracare.pharmacy;

import in.amracare.tenancy.TenantScope;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * DEV-040: medicines given to a patient at a branch, as billing needs them (handbook 9w). Each dispensed line comes with
 * what is left after returns (units and price less credit notes) and its item's GST rate and HSN code. Billing decides
 * which are already on a bill. No permission checks: billing checks BILL_CREATE before calling.
 */
@Service
public class DispensedForBilling {
    public record Line(UUID dispensationLineId, String dispensationNumber, Instant dispensedAt, String itemName, String batchNo, long qty,
                       long pricePaise, BigDecimal gstRate, String hsnCode, String unit) {}

    private final JdbcClient jdbc;

    DispensedForBilling(JdbcClient jdbc) { this.jdbc = jdbc; }

    /** The patient's dispensed lines at the branch in the last 90 days, net of returns, newest first; fully returned lines left out. */
    public List<Line> forPatient(UUID tenant, UUID facility, UUID patientId, Instant since) {
        TenantScope.apply(jdbc, tenant);
        return jdbc.sql("""
                SELECT l.id, d.number, d.dispensed_at, l.item_name, b.batch_no, i.gst_rate, i.hsn_code, i.base_unit,
                       l.qty_units - coalesce(r.qty, 0) AS qty, l.price_paise - coalesce(r.credit, 0) AS price
                  FROM dispensation_line l JOIN dispensation d ON d.id = l.dispensation_id JOIN stock_batch b ON b.id = l.batch_id
                  JOIN stock_item i ON i.id = l.item_id
                  LEFT JOIN (SELECT dispensation_line_id, sum(qty_units) AS qty, sum(credit_paise) AS credit FROM dispense_return_line GROUP BY dispensation_line_id) r
                    ON r.dispensation_line_id = l.id
                 WHERE d.facility_id = ? AND d.patient_id = ? AND d.dispensed_at >= ? AND l.qty_units - coalesce(r.qty, 0) > 0
                 ORDER BY d.dispensed_at DESC, l.line_no""")
            .params(facility, patientId, java.sql.Timestamp.from(since))
            .query((rs, n) -> new Line(rs.getObject(1, UUID.class), rs.getString(2), rs.getTimestamp(3).toInstant(), rs.getString(4), rs.getString(5),
                rs.getLong("qty"), rs.getLong("price"), rs.getBigDecimal(6), rs.getString(7), rs.getString(8).toLowerCase(java.util.Locale.ROOT))).list();
    }

    /** DEV-041: a credit note (a return, 9u) as payments needs it. */
    public record CreditNote(UUID id, String number, UUID facilityId, UUID patientId, long creditPaise, Instant returnedAt) {}

    private static final String NOTE = """
            SELECT r.id, r.number, r.facility_id, d.patient_id, r.credit_paise, r.returned_at FROM dispense_return r
              JOIN dispensation d ON d.id = r.dispensation_id""";

    public java.util.Optional<CreditNote> creditNote(UUID tenant, UUID id) {
        TenantScope.apply(jdbc, tenant);
        return jdbc.sql(NOTE + " WHERE r.id = ?").param(id).query((rs, n) -> note(rs)).optional();
    }

    /** The patient's credit notes at the branch, newest first. */
    public List<CreditNote> creditNotes(UUID tenant, UUID facility, UUID patientId) {
        TenantScope.apply(jdbc, tenant);
        return jdbc.sql(NOTE + " WHERE r.facility_id = ? AND d.patient_id = ? AND r.credit_paise > 0 ORDER BY r.returned_at DESC LIMIT 50")
            .params(facility, patientId).query((rs, n) -> note(rs)).list();
    }

    private static CreditNote note(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new CreditNote(rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, UUID.class), rs.getObject(4, UUID.class), rs.getLong(5),
            rs.getTimestamp(6).toInstant());
    }
}
