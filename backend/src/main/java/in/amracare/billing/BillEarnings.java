package in.amracare.billing;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * DEV-075: what the payout module may read of a bill (handbook 9az): its final figures, the lines a doctor earns and the
 * patient's money on it. The tenant must already be applied; joins the caller's transaction.
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class BillEarnings {
    private final JdbcClient jdbc;
    private final Allocations allocations;

    BillEarnings(JdbcClient jdbc, Allocations allocations) { this.jdbc = jdbc; this.allocations = allocations; }

    public record Head(UUID id, UUID facilityId, String number, String status, long payablePaise, Instant finalisedAt) {}

    public record Line(UUID id, int lineNo, UUID doctorId, UUID chargeItemId, String kind, String description, int qty, long taxablePaise) {}

    public Optional<Head> head(UUID bill) {
        return jdbc.sql("SELECT id, facility_id, number, status, payable_paise, finalised_at FROM bill WHERE id = ?").param(bill)
            .query((rs, n) -> new Head(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4), rs.getLong(5),
                rs.getTimestamp(6) == null ? null : rs.getTimestamp(6).toInstant())).optional();
    }

    /** The bill's lines that name a doctor (not removed, not released). */
    public List<Line> doctorLines(UUID bill) {
        return jdbc.sql("""
                SELECT l.id, l.line_no, l.doctor_id, l.charge_item_id, c.kind, l.description, l.qty, l.taxable_paise
                  FROM bill_line l LEFT JOIN charge_item c ON c.id = l.charge_item_id
                 WHERE l.bill_id = ? AND l.doctor_id IS NOT NULL AND NOT l.removed AND NOT l.released ORDER BY l.line_no""").param(bill)
            .query((rs, n) -> new Line(rs.getObject(1, UUID.class), rs.getInt(2), rs.getObject(3, UUID.class), rs.getObject(4, UUID.class), rs.getString(5),
                rs.getString(6), rs.getInt(7), rs.getLong(8))).list();
    }

    /** The patient's money on the bill, net of moves back (credit notes, cancellations). */
    public long patientPaid(UUID bill) { return allocations.onBill(bill); }
}
