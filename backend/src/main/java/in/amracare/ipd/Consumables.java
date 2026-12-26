package in.amracare.ipd;

import in.amracare.audit.AuditLog;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.identity.StaffNames;
import in.amracare.ipd.AdmissionDtos.Admission;
import in.amracare.ipd.ChargeDtos.*;
import in.amracare.pharmacy.BedsideStock;
import in.amracare.shared.Ids;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * DEV-054 scan-to-bill consumables at the bedside (handbook 9an). A nurse (BED_MANAGE) scans a consumable for an
 * admitted patient: the stock leaves the chosen location and the patient's charge lines are written in one
 * transaction, so stock and charges always agree. A scan made by mistake is undone within a day by reversing lines
 * and a return to the same batch and location, again together.
 */
@Service
public class Consumables {
    static final Duration UNDO_WINDOW = Duration.ofHours(24);
    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final Admissions admissions;
    private final BedsideStock stock;
    private final RunningBills bills;
    private final Clock clock;

    Consumables(JdbcClient jdbc, AuditLog audit, Admissions admissions, BedsideStock stock, RunningBills bills, Clock clock) {
        this.jdbc = jdbc; this.audit = audit; this.admissions = admissions; this.stock = stock; this.bills = bills; this.clock = clock;
    }

    @Transactional
    public Charges use(CurrentUser user, UUID branch, UUID admissionId, ConsumableUse in) {
        Access.require(user, Permission.BED_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        Admission a = lockOpen(branch, admissionId);
        BedsideStock.Pick pick = stock.resolve(in.barcode(), in.itemId(), in.qty());
        UUID group = Ids.newId();
        String by = user.userId(), byName = StaffNames.of(user);
        Timestamp now = Timestamp.from(clock.instant());
        long total = 0;
        List<BedsideStock.Taken> taken = stock.take(user.tenantId(), branch, in.locationId(), pick, admissionId, group, by, byName);
        for (BedsideStock.Taken t : taken) {
            jdbc.sql("""
                INSERT INTO ipd_charge (id, tenant_id, facility_id, admission_id, kind, description, stock_item_id, batch_id, location_id, movement_id,
                                        qty_units, amount_paise, gst_rate, hsn_sac, group_id, charged_at, charged_by, charged_name)
                VALUES (?, ?, ?, ?, 'CONSUMABLE', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(Ids.newId(), user.tenantId(), branch, admissionId, t.itemName(), t.itemId(), t.batchId(), in.locationId(), t.movementId(),
                    t.units(), t.pricePaise(), t.gstRate(), t.hsnCode(), group, now, by, byName).update();
            total += t.pricePaise();
        }
        audit.record("ipd.consumable_used", "admission", admissionId, branch, Map.of("item", pick.itemName(), "units", pick.units(),
            "amount", Beds.rupees(total), "group", group.toString()));
        bills.check(user.tenantId(), admissionId);   // DEV-057
        return charges(a);
    }

    @Transactional
    public Charges undo(CurrentUser user, UUID branch, UUID admissionId, UUID groupId, ConsumableUndo in) {
        Access.require(user, Permission.BED_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        Admission a = lockOpen(branch, admissionId);
        record Line(UUID id, String description, UUID batchId, UUID locationId, long units, long amount, BigDecimal gst, String hsn, Instant at) {}
        List<Line> lines = jdbc.sql("""
                SELECT id, description, batch_id, location_id, qty_units, amount_paise, gst_rate, hsn_sac, charged_at FROM ipd_charge
                 WHERE admission_id = ? AND group_id = ? AND reverses IS NULL AND kind = 'CONSUMABLE' ORDER BY charged_at, id""").params(admissionId, groupId)
            .query((rs, n) -> new Line(rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, UUID.class), rs.getObject(4, UUID.class), rs.getLong(5),
                rs.getLong(6), rs.getBigDecimal(7), rs.getString(8), rs.getTimestamp(9).toInstant())).list();
        if (lines.isEmpty()) throw new UserError("charge-not-found", "That charge was not found for this patient.");
        if (lines.get(0).at().plus(UNDO_WINDOW).isBefore(clock.instant()))
            throw new UserError("undo-too-late", "A consumable can be undone only within a day of scanning it. Ask billing for a credit instead.");
        long reversed = jdbc.sql("SELECT count(*) FROM ipd_charge WHERE reverses IN (SELECT id FROM ipd_charge WHERE group_id = ?)").param(groupId).query(Long.class).single();
        if (reversed > 0) throw new UserError("charge-undone", "That scan has already been undone.");
        String reason = in.reason().strip();
        UUID group = Ids.newId();
        String by = user.userId(), byName = StaffNames.of(user);
        Timestamp now = Timestamp.from(clock.instant());
        for (Line l : lines) {
            stock.putBack(user.tenantId(), branch, l.locationId(), l.batchId(), l.units(), "Undo: " + reason, admissionId, group, by, byName);
            UUID movement = jdbc.sql("SELECT id FROM stock_movement WHERE group_id = ? AND batch_id = ? AND ref_type = 'bedside-undo' ORDER BY at DESC, id LIMIT 1")
                .params(group, l.batchId()).query(UUID.class).single();
            try {
                jdbc.sql("""
                    INSERT INTO ipd_charge (id, tenant_id, facility_id, admission_id, kind, description, stock_item_id, batch_id, location_id, movement_id,
                                            qty_units, amount_paise, gst_rate, hsn_sac, group_id, reverses, reason, charged_at, charged_by, charged_name)
                    SELECT ?, tenant_id, facility_id, admission_id, kind, description, stock_item_id, batch_id, location_id, ?, ?, ?, gst_rate, hsn_sac, ?, id, ?, ?, ?, ?
                      FROM ipd_charge WHERE id = ?""")
                    .params(Ids.newId(), movement, -l.units(), -l.amount(), group, reason, now, by, byName, l.id()).update();
            } catch (org.springframework.dao.DuplicateKeyException e) {
                throw new UserError("charge-undone", "That scan has already been undone.");
            }
        }
        audit.record("ipd.consumable_undone", "admission", admissionId, branch, Map.of("group", groupId.toString(), "item", lines.get(0).description(), "reason", reason));
        return charges(a);
    }

    @Transactional(readOnly = true)
    public Charges list(CurrentUser user, UUID branch, UUID admissionId) {
        if (!Access.can(user, Permission.BED_MANAGE, branch)) Access.require(user, Permission.BILL_CREATE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return charges(admissions.load(branch, admissionId));
    }

    @Transactional(readOnly = true)
    public List<BedsideItem> usable(CurrentUser user, UUID branch, UUID locationId, String q) {
        Access.require(user, Permission.BED_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return stock.usable(branch, locationId, q).stream()
            .map(u -> new BedsideItem(u.itemId(), u.name(), u.baseUnit(), u.available(), Beds.rupees(u.unitPricePaise()))).toList();
    }

    /** The admission, open, its row share-locked so a discharge cannot close it while the charge is written. */
    private Admission lockOpen(UUID branch, UUID admissionId) {
        jdbc.sql("SELECT id FROM admission WHERE id = ? AND facility_id = ? FOR SHARE").params(admissionId, branch).query(UUID.class).optional()
            .orElseThrow(() -> new UserError("admission-not-found", "That admission was not found."));
        Admission a = admissions.load(branch, admissionId);
        if (a.status() != AdmissionDtos.AdmissionStatus.ADMITTED) throw new UserError("admission-closed", "This patient has been discharged.");
        return a;
    }

    private Charges charges(Admission a) {
        Instant now = clock.instant();
        List<ChargeLine> lines = jdbc.sql("""
                SELECT c.*, b.batch_no, l.name AS loc,
                       EXISTS (SELECT 1 FROM ipd_charge r WHERE r.reverses = c.id) AS reversed
                  FROM ipd_charge c LEFT JOIN stock_batch b ON b.id = c.batch_id LEFT JOIN stock_location l ON l.id = c.location_id
                 WHERE c.admission_id = ? ORDER BY c.charged_at, c.id""").param(a.id())
            .query((rs, n) -> {
                boolean reversed = rs.getBoolean("reversed");
                UUID reverses = rs.getObject("reverses", UUID.class);
                Instant at = rs.getTimestamp("charged_at").toInstant();
                return new ChargeLine(rs.getObject("id", UUID.class), rs.getObject("group_id", UUID.class), ChargeKind.valueOf(rs.getString("kind")),
                    rs.getString("description"), rs.getString("batch_no"), rs.getString("loc"), rs.getLong("qty_units"), Beds.rupees(rs.getLong("amount_paise")),
                    rs.getBigDecimal("gst_rate").stripTrailingZeros().toPlainString(), at, rs.getString("charged_name"), reverses, rs.getString("reason"),
                    reversed, "CONSUMABLE".equals(rs.getString("kind")) && reverses == null && !reversed && !at.plus(UNDO_WINDOW).isBefore(now),
                    (Integer) rs.getObject("bed_day"));
            }).list();
        long total = jdbc.sql("SELECT coalesce(sum(amount_paise), 0) FROM ipd_charge WHERE admission_id = ?").param(a.id()).query(Long.class).single();
        return new Charges(a.id(), a.number(), a.patientName(), lines, Beds.rupees(total));
    }
}
