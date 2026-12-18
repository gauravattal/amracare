package in.amracare.pharmacy;

import in.amracare.audit.AuditLog;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.identity.StaffNames;
import in.amracare.numbering.NumberSeries;
import in.amracare.pharmacy.LedgerDtos.Kind;
import in.amracare.pharmacy.PurchaseDtos.*;
import in.amracare.shared.Ids;
import in.amracare.shared.IstClock;
import in.amracare.shared.Money;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.HtmlUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;

/**
 * DEV-035 suppliers, purchase orders and goods receipt (handbook 9s). A GRN matches the supplier's invoice line by line:
 * each line names the batch printed on the packs (made if new; an existing batch must have the same expiry and MRP,
 * EC-27), paid and free packs, rate, discount and GST. Stock comes in through {@link StockLedger#receiveInternal}: paid
 * units at their cost, free units at zero cost (EC-26), and the item's average cost at the branch is recalculated.
 * The cost of one unit (GST included) may not exceed the MRP's price of one unit. Our own labels (EC-31) print batch,
 * expiry and MRP for every pack received.
 */
@Service
public class Purchases {
    static final int MAX_LABELS = 1000;
    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final Clock clock;
    private final NumberSeries numbers;
    private final StockItems items;
    private final StockLedger ledger;

    Purchases(JdbcClient jdbc, AuditLog audit, Clock clock, NumberSeries numbers, StockItems items, StockLedger ledger) {
        this.jdbc = jdbc; this.audit = audit; this.clock = clock; this.numbers = numbers; this.items = items; this.ledger = ledger;
    }

    // ---------------------------------------------------------------- suppliers

    @Transactional
    public List<Supplier> suppliers(CurrentUser user, UUID branch, String q, boolean includeInactive) {
        requireRead(user, branch);
        TenantScope.apply(jdbc, user.tenantId());
        String like = "%" + (q == null ? "" : q.strip().toLowerCase(Locale.ROOT)) + "%";
        return jdbc.sql("SELECT * FROM supplier WHERE lower(name) LIKE ? AND (? OR active) ORDER BY lower(name) LIMIT 200")
            .params(like, includeInactive).query((rs, n) -> new Supplier(rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("gstin"),
                rs.getString("phone"), rs.getString("address"), rs.getBoolean("active"), rs.getInt("version"))).list();
    }

    @Transactional
    public Supplier addSupplier(CurrentUser user, UUID branch, SupplierInput in) {
        requireSupplierManage(user, branch);
        TenantScope.apply(jdbc, user.tenantId());
        UUID id = Ids.newId();
        try {
            jdbc.sql("INSERT INTO supplier (id, tenant_id, name, gstin, phone, address, created_at, created_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?)")
                .params(id, user.tenantId(), in.name().strip(), blank(in.gstin()), blank(in.phone()), blank(in.address()), now(), user.userId()).update();
        } catch (DuplicateKeyException e) {
            throw new UserError("supplier-exists", "A supplier with this name already exists.");
        }
        audit.record("purchase.supplier_added", "supplier", id, branch, Map.of("name", in.name().strip()));
        return supplier(id);
    }

    @Transactional
    public Supplier updateSupplier(CurrentUser user, UUID branch, UUID id, SupplierInput in) {
        requireSupplierManage(user, branch);
        TenantScope.apply(jdbc, user.tenantId());
        supplier(id);
        if (in.version() == null) throw new UserError("supplier-changed", "Reload the supplier and try again.");
        int n;
        try {
            n = jdbc.sql("""
                    UPDATE supplier SET name = ?, gstin = ?, phone = ?, address = ?, active = ?, version = version + 1, updated_at = ?, updated_by = ?
                     WHERE id = ? AND version = ?""")
                .params(in.name().strip(), blank(in.gstin()), blank(in.phone()), blank(in.address()), in.active() == null || in.active(), now(), user.userId(),
                    id, in.version()).update();
        } catch (DuplicateKeyException e) {
            throw new UserError("supplier-exists", "A supplier with this name already exists.");
        }
        if (n == 0) throw new UserError("supplier-changed", "Someone else changed this supplier. Reload and try again.");
        audit.record("purchase.supplier_changed", "supplier", id, branch, Map.of("name", in.name().strip()));
        return supplier(id);
    }

    private Supplier supplier(UUID id) {
        return jdbc.sql("SELECT * FROM supplier WHERE id = ?").param(id)
            .query((rs, n) -> new Supplier(rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("gstin"), rs.getString("phone"),
                rs.getString("address"), rs.getBoolean("active"), rs.getInt("version"))).optional()
            .orElseThrow(() -> new UserError("supplier-not-found", "That supplier was not found."));
    }

    // ---------------------------------------------------------------- purchase orders

    @Transactional
    public Order placeOrder(CurrentUser user, UUID branch, OrderInput in) {
        Access.require(user, Permission.STOCK_ADJUST, branch);
        TenantScope.apply(jdbc, user.tenantId());
        if (!supplier(in.supplierId()).active()) throw new UserError("supplier-inactive", "That supplier is switched off.");
        UUID id = Ids.newId();
        String number = number(user.tenantId(), branch, "po", "PO");
        jdbc.sql("""
            INSERT INTO purchase_order (id, tenant_id, facility_id, number, supplier_id, status, note, ordered_at, ordered_by, ordered_name)
            VALUES (?, ?, ?, ?, ?, 'ORDERED', ?, ?, ?, ?)""")
            .params(id, user.tenantId(), branch, number, in.supplierId(), blank(in.note()), now(), user.userId(), StaffNames.of(user)).update();
        int lineNo = 0;
        for (OrderLineInput l : in.lines()) {
            packOf(l.itemId(), l.packId());
            jdbc.sql("INSERT INTO purchase_order_line (id, tenant_id, order_id, line_no, item_id, pack_id, qty_packs, rate_paise) VALUES (?, ?, ?, ?, ?, ?, ?, ?)")
                .params(Ids.newId(), user.tenantId(), id, ++lineNo, l.itemId(), l.packId(), l.qtyPacks(), l.rate() == null ? null : Money.parse(l.rate()).paise()).update();
        }
        audit.record("purchase.order_placed", "purchase_order", id, branch, Map.of("number", number, "lines", lineNo));
        return order(id);
    }

    @Transactional
    public Order cancelOrder(CurrentUser user, UUID branch, UUID id, CancelOrder in) {
        Access.require(user, Permission.STOCK_ADJUST, branch);
        TenantScope.apply(jdbc, user.tenantId());
        Order o = orderAt(id, branch);
        if (o.status() != OrderStatus.ORDERED) throw new UserError("order-not-open", "Only an order with nothing received yet can be cancelled.");
        int n = jdbc.sql("UPDATE purchase_order SET status = 'CANCELLED', cancelled_at = ?, cancel_reason = ?, version = version + 1 WHERE id = ? AND version = ? AND status = 'ORDERED'")
            .params(now(), in.reason().strip(), id, in.version()).update();
        if (n == 0) throw new UserError("order-changed", "This order was changed. Reload and try again.");
        audit.record("purchase.order_cancelled", "purchase_order", id, branch, Map.of("number", o.number(), "reason", in.reason().strip()));
        return order(id);
    }

    @Transactional
    public List<Order> orders(CurrentUser user, UUID branch, boolean openOnly) {
        requireRead(user, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return jdbc.sql("SELECT id FROM purchase_order WHERE facility_id = ? AND (NOT ? OR status IN ('ORDERED', 'PART_RECEIVED')) ORDER BY ordered_at DESC LIMIT 100")
            .params(branch, openOnly).query(UUID.class).list().stream().map(this::order).toList();
    }

    @Transactional
    public Order getOrder(CurrentUser user, UUID branch, UUID id) {
        requireRead(user, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return orderAt(id, branch);
    }

    private Order orderAt(UUID id, UUID branch) {
        Order o = order(id);
        UUID f = jdbc.sql("SELECT facility_id FROM purchase_order WHERE id = ?").param(id).query(UUID.class).single();
        if (!f.equals(branch)) throw new UserError("order-not-found", "That purchase order was not found at this branch.");
        return o;
    }

    private Order order(UUID id) {
        var lines = jdbc.sql("""
                SELECT l.*, i.name AS item, p.name AS pack, p.units FROM purchase_order_line l JOIN stock_item i ON i.id = l.item_id
                  JOIN stock_pack p ON p.id = l.pack_id WHERE l.order_id = ? ORDER BY l.line_no""").param(id)
            .query((rs, n) -> {
                long rate = rs.getLong("rate_paise");
                return new OrderLine(rs.getObject("id", UUID.class), rs.getInt("line_no"), rs.getObject("item_id", UUID.class), rs.getString("item"),
                    rs.getObject("pack_id", UUID.class), rs.getString("pack"), rs.getInt("units"), rs.getInt("qty_packs"),
                    rs.wasNull() ? null : StockItems.rupees(new Money(rate)), (long) rs.getInt("qty_packs") * rs.getInt("units"), rs.getLong("received_units"));
            }).list();
        return jdbc.sql("SELECT o.*, s.name AS supplier FROM purchase_order o JOIN supplier s ON s.id = o.supplier_id WHERE o.id = ?").param(id)
            .query((rs, n) -> new Order(id, rs.getString("number"), rs.getObject("supplier_id", UUID.class), rs.getString("supplier"),
                OrderStatus.valueOf(rs.getString("status")), rs.getString("note"), rs.getTimestamp("ordered_at").toInstant(), rs.getString("ordered_name"),
                rs.getString("cancel_reason"), rs.getInt("version"), lines)).optional()
            .orElseThrow(() -> new UserError("order-not-found", "That purchase order was not found."));
    }

    // ---------------------------------------------------------------- goods receipt

    private record Line(GrnLineInput in, StockItems.PackRow pack, StockItems.PackRow mrpPack, Money rate, BigDecimal discount, BigDecimal gst,
                        long units, long freeUnits, Money amount, Money mrp) {}

    @Transactional
    public Grn receive(CurrentUser user, UUID branch, GrnInput in) {
        Access.require(user, Permission.STOCK_ADJUST, branch);
        TenantScope.apply(jdbc, user.tenantId());
        UUID tenant = user.tenantId();
        if (!supplier(in.supplierId()).active()) throw new UserError("supplier-inactive", "That supplier is switched off.");
        if (in.invoiceDate().isAfter(today())) throw new UserError("invoice-date-future", "The invoice date cannot be after today.");
        StockLedger.Loc loc = ledger.location(in.locationId(), branch);

        // the order, locked so two receipts against it count correctly
        Map<UUID, UUID> orderLineItem = new HashMap<>();
        if (in.orderId() != null) {
            String status = jdbc.sql("SELECT status FROM purchase_order WHERE id = ? AND facility_id = ? FOR UPDATE").params(in.orderId(), branch)
                .query(String.class).optional().orElseThrow(() -> new UserError("order-not-found", "That purchase order was not found at this branch."));
            if (status.equals("CANCELLED") || status.equals("RECEIVED")) throw new UserError("order-not-open", "That purchase order is " + status.toLowerCase(Locale.ROOT).replace('_', ' ') + ".");
            UUID orderSupplier = jdbc.sql("SELECT supplier_id FROM purchase_order WHERE id = ?").param(in.orderId()).query(UUID.class).single();
            if (!orderSupplier.equals(in.supplierId())) throw new UserError("order-other-supplier", "That purchase order is with another supplier.");
            jdbc.sql("SELECT id, item_id FROM purchase_order_line WHERE order_id = ?").param(in.orderId())
                .query((rs, n) -> orderLineItem.put(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class))).list();
        }

        // work out every line before anything is written
        List<Line> lines = new ArrayList<>();
        Money total = Money.ZERO;
        long labels = 0;
        for (GrnLineInput l : in.lines()) {
            if (l.orderLineId() != null && !l.itemId().equals(orderLineItem.get(l.orderLineId())))
                throw new UserError("order-line-not-found", "A line does not match the purchase order.");
            var pack = packOf(l.itemId(), l.packId());
            var mrpPack = packOf(l.itemId(), l.mrpPackId());
            int free = l.freePacks() == null ? 0 : l.freePacks();
            if (l.qtyPacks() + free == 0) throw new UserError("bad-quantity", "Each line needs a quantity.");
            Money rate = Money.parse(l.rate());
            BigDecimal disc = new BigDecimal(l.discountPct() == null ? "0" : l.discountPct()), gst = new BigDecimal(l.gstRate());
            if (disc.compareTo(BigDecimal.valueOf(100)) > 0) throw new UserError("bad-discount", "A discount cannot be more than 100%.");
            if (gst.compareTo(BigDecimal.valueOf(40)) > 0) throw new UserError("bad-gst", "GST cannot be more than 40%.");
            Money afterDiscount = new Money(BigDecimal.valueOf(rate.times(l.qtyPacks()).paise()).multiply(BigDecimal.valueOf(100).subtract(disc))
                .divide(BigDecimal.valueOf(100), 0, RoundingMode.HALF_UP).longValueExact());
            Money amount = afterDiscount.plus(afterDiscount.percent(gst.toPlainString()));
            long units = (long) l.qtyPacks() * pack.units(), freeUnits = (long) free * pack.units();
            Money mrp = Money.parse(l.mrp());
            // EC-27: what we pay for one unit (GST included) may not exceed what the MRP lets us charge for it
            if (units > 0 && BigDecimal.valueOf(amount.paise()).multiply(BigDecimal.valueOf(mrpPack.units()))
                    .compareTo(BigDecimal.valueOf(mrp.paise()).multiply(BigDecimal.valueOf(units))) > 0)
                throw new UserError("rate-above-mrp", "The cost of " + itemName(l.itemId()) + " batch " + l.batchNo().toUpperCase(Locale.ROOT)
                    + " is above its MRP. Check the rate, GST and MRP on the invoice.");
            lines.add(new Line(l, pack, mrpPack, rate, disc, gst, units, freeUnits, amount, mrp));
            total = total.plus(amount);
            labels += l.qtyPacks() + free;
        }
        if (in.invoiceTotal() != null && Math.abs(Money.parse(in.invoiceTotal()).paise() - total.paise()) > 100)
            throw new UserError("total-mismatch", "The lines add up to ₹" + StockItems.rupees(total) + ", not ₹" + in.invoiceTotal() + ". Check the lines against the invoice.");

        UUID id = Ids.newId(), group = Ids.newId();
        String number = number(tenant, branch, "grn", "GRN");
        try {
            jdbc.sql("""
                INSERT INTO grn (id, tenant_id, facility_id, number, supplier_id, order_id, location_id, invoice_no, invoice_date, total_paise, group_id,
                                 received_at, received_by, received_name) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(id, tenant, branch, number, in.supplierId(), in.orderId(), loc.id(), in.invoiceNo().strip(), in.invoiceDate(), total.paise(), group,
                    now(), user.userId(), StaffNames.of(user)).update();
        } catch (DuplicateKeyException e) {
            throw new UserError("invoice-received", "Invoice " + in.invoiceNo().strip() + " from this supplier has already been received.");
        }
        String by = user.userId(), byName = StaffNames.of(user);
        int lineNo = 0;
        for (Line l : lines) {
            UUID batchId = items.batchFor(tenant, l.in().itemId(), l.in().batchNo(), YearMonth.parse(l.in().expiry()), l.mrp(), l.in().mrpPackId(),
                l.in().manufacturer(), by);
            StockLedger.Bat b = ledger.batch(batchId);
            BigDecimal unitCost = BigDecimal.valueOf(l.amount().paise()).divide(BigDecimal.valueOf(l.units() + l.freeUnits()), 4, RoundingMode.HALF_UP);
            jdbc.sql("""
                INSERT INTO grn_line (id, tenant_id, grn_id, line_no, order_line_id, item_id, batch_id, pack_id, qty_packs, free_packs, units, free_units,
                                      rate_paise, discount_pct, gst_rate, amount_paise, unit_cost_paise) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(Ids.newId(), tenant, id, ++lineNo, l.in().orderLineId(), l.in().itemId(), batchId, l.in().packId(), l.in().qtyPacks(),
                    l.in().freePacks() == null ? 0 : l.in().freePacks(), l.units(), l.freeUnits(), l.rate().paise(), l.discount(), l.gst(), l.amount().paise(), unitCost).update();
            averageCost(tenant, branch, l.in().itemId(), l.units() + l.freeUnits(), l.amount());
            if (l.units() > 0) {
                BigDecimal paidCost = BigDecimal.valueOf(l.amount().paise()).divide(BigDecimal.valueOf(l.units()), 4, RoundingMode.HALF_UP);
                ledger.receiveInternal(tenant, loc, b, l.units(), paidCost, Kind.RECEIPT, "GRN " + number, "grn", id, group, by, byName);
            }
            if (l.freeUnits() > 0)
                ledger.receiveInternal(tenant, loc, b, l.freeUnits(), BigDecimal.ZERO, Kind.RECEIPT, "GRN " + number + ", free", "grn", id, group, by, byName);
            if (l.in().orderLineId() != null)
                jdbc.sql("UPDATE purchase_order_line SET received_units = received_units + ? WHERE id = ?").params(l.units() + l.freeUnits(), l.in().orderLineId()).update();
        }
        if (in.orderId() != null) {
            long open = jdbc.sql("""
                    SELECT count(*) FROM purchase_order_line l JOIN stock_pack p ON p.id = l.pack_id WHERE l.order_id = ? AND l.received_units < l.qty_packs::bigint * p.units""")
                .param(in.orderId()).query(Long.class).single();
            jdbc.sql("UPDATE purchase_order SET status = ?, version = version + 1 WHERE id = ?").params(open == 0 ? "RECEIVED" : "PART_RECEIVED", in.orderId()).update();
        }
        audit.record("purchase.grn_received", "grn", id, branch, Map.of("number", number, "invoice", in.invoiceNo().strip(), "total", StockItems.rupees(total),
            "lines", lineNo, "labels", labels));
        return grn(id);
    }

    /**
     * EC-26: moving average cost of one unit at the branch. Stock already here keeps its old average; the new units
     * (free ones included, at zero) bring their amount. The row is locked so two receipts of an item take turns.
     */
    private void averageCost(UUID tenant, UUID branch, UUID itemId, long newUnits, Money amount) {
        BigDecimal receiptCost = BigDecimal.valueOf(amount.paise()).divide(BigDecimal.valueOf(newUnits), 4, RoundingMode.HALF_UP);
        int fresh = jdbc.sql("""
                INSERT INTO stock_item_cost (tenant_id, facility_id, item_id, avg_unit_cost_paise, updated_at) VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (facility_id, item_id) DO NOTHING""").params(tenant, branch, itemId, receiptCost, now()).update();
        if (fresh == 1) return;
        BigDecimal old = jdbc.sql("SELECT avg_unit_cost_paise FROM stock_item_cost WHERE facility_id = ? AND item_id = ? FOR UPDATE").params(branch, itemId)
            .query(BigDecimal.class).single();
        long onHand = jdbc.sql("""
                SELECT coalesce(sum(b.qty_units), 0) FROM stock_balance b JOIN stock_location l ON l.id = b.location_id WHERE l.facility_id = ? AND b.item_id = ?""")
            .params(branch, itemId).query(Long.class).single();
        BigDecimal avg = old.multiply(BigDecimal.valueOf(onHand)).add(BigDecimal.valueOf(amount.paise()))
            .divide(BigDecimal.valueOf(onHand + newUnits), 4, RoundingMode.HALF_UP);
        jdbc.sql("UPDATE stock_item_cost SET avg_unit_cost_paise = ?, updated_at = ? WHERE facility_id = ? AND item_id = ?").params(avg, now(), branch, itemId).update();
    }

    @Transactional
    public ItemCost cost(CurrentUser user, UUID branch, UUID itemId) {
        requireRead(user, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return new ItemCost(itemId, jdbc.sql("SELECT avg_unit_cost_paise FROM stock_item_cost WHERE facility_id = ? AND item_id = ?").params(branch, itemId)
            .query(BigDecimal.class).optional().map(Purchases::costRupees).orElse(null));
    }

    @Transactional
    public List<Grn> grns(CurrentUser user, UUID branch) {
        requireRead(user, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return jdbc.sql("SELECT id FROM grn WHERE facility_id = ? ORDER BY received_at DESC, number DESC LIMIT 50").param(branch)
            .query(UUID.class).list().stream().map(this::grn).toList();
    }

    @Transactional
    public Grn getGrn(CurrentUser user, UUID branch, UUID id) {
        requireRead(user, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return grnAt(id, branch);
    }

    /** EC-31: a page of our own labels, one per pack received (paid and free), for the browser to print. */
    @Transactional
    public String labels(CurrentUser user, UUID branch, UUID id) {
        requireRead(user, branch);
        TenantScope.apply(jdbc, user.tenantId());
        Grn g = grnAt(id, branch);
        StringBuilder html = new StringBuilder("""
            <!DOCTYPE html><html lang="en"><head><meta charset="utf-8"><title>Labels %s</title><style>
            @page { size: A4; margin: 8mm; } body { font-family: 'Noto Sans', Arial, sans-serif; margin: 0; }
            .sheet { display: grid; grid-template-columns: repeat(3, 1fr); gap: 2mm; }
            .label { border: 1px dashed #888; padding: 2mm 3mm; font-size: 9pt; line-height: 1.3; break-inside: avoid; height: 22mm; overflow: hidden; }
            .label b { font-size: 10pt; display: block; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
            </style></head><body><div class="sheet">
            """.formatted(esc(g.number())));
        int n = 0;
        for (GrnLine l : g.lines()) {
            String[] parts = l.expiryMonth().split("-");
            String one = "<div class=\"label\"><b>" + esc(l.itemName()) + "</b>Batch " + esc(l.batchNo()) + " · Exp " + parts[1] + "/" + parts[0]
                + "<br>MRP ₹" + esc(l.mrp()) + " per " + esc(l.mrpPackName()) + "<br><small>" + esc(g.number()) + " · " + esc(l.packName()) + "</small></div>\n";
            for (int i = 0; i < l.qtyPacks() + l.freePacks() && n < MAX_LABELS; i++, n++) html.append(one);
        }
        return html.append("</div></body></html>\n").toString();
    }

    private Grn grnAt(UUID id, UUID branch) {
        UUID f = jdbc.sql("SELECT facility_id FROM grn WHERE id = ?").param(id).query(UUID.class).optional()
            .orElseThrow(() -> new UserError("grn-not-found", "That goods receipt was not found."));
        if (!f.equals(branch)) throw new UserError("grn-not-found", "That goods receipt was not found at this branch.");
        return grn(id);
    }

    private Grn grn(UUID id) {
        var lines = jdbc.sql("""
                SELECT l.*, i.name AS item, b.batch_no, b.expiry_date, b.mrp_paise, mp.name AS mrp_pack, p.name AS pack
                  FROM grn_line l JOIN stock_item i ON i.id = l.item_id JOIN stock_batch b ON b.id = l.batch_id
                  JOIN stock_pack mp ON mp.id = b.mrp_pack_id JOIN stock_pack p ON p.id = l.pack_id WHERE l.grn_id = ? ORDER BY l.line_no""").param(id)
            .query((rs, n) -> new GrnLine(rs.getInt("line_no"), rs.getObject("item_id", UUID.class), rs.getString("item"), rs.getObject("batch_id", UUID.class),
                rs.getString("batch_no"), YearMonth.from(rs.getObject("expiry_date", LocalDate.class)).toString(), StockItems.rupees(new Money(rs.getLong("mrp_paise"))),
                rs.getString("mrp_pack"), rs.getString("pack"), rs.getInt("qty_packs"), rs.getInt("free_packs"), rs.getLong("units"), rs.getLong("free_units"),
                StockItems.rupees(new Money(rs.getLong("rate_paise"))), rs.getBigDecimal("discount_pct").stripTrailingZeros().toPlainString(),
                rs.getBigDecimal("gst_rate").stripTrailingZeros().toPlainString(), StockItems.rupees(new Money(rs.getLong("amount_paise"))),
                costRupees(rs.getBigDecimal("unit_cost_paise")))).list();
        int labels = (int) Math.min(MAX_LABELS, lines.stream().mapToLong(l -> l.qtyPacks() + l.freePacks()).sum());
        return jdbc.sql("""
                SELECT g.*, s.name AS supplier, o.number AS order_number, l.name AS loc FROM grn g JOIN supplier s ON s.id = g.supplier_id
                  LEFT JOIN purchase_order o ON o.id = g.order_id JOIN stock_location l ON l.id = g.location_id WHERE g.id = ?""").param(id)
            .query((rs, n) -> new Grn(id, rs.getString("number"), rs.getObject("supplier_id", UUID.class), rs.getString("supplier"),
                rs.getObject("order_id", UUID.class), rs.getString("order_number"), rs.getObject("location_id", UUID.class), rs.getString("loc"),
                rs.getString("invoice_no"), rs.getObject("invoice_date", LocalDate.class), StockItems.rupees(new Money(rs.getLong("total_paise"))),
                rs.getTimestamp("received_at").toInstant(), rs.getString("received_name"), labels, lines)).single();
    }

    // ---------------------------------------------------------------- helpers

    private StockItems.PackRow packOf(UUID itemId, UUID packId) {
        return jdbc.sql("SELECT p.id, p.name, p.units FROM stock_pack p JOIN stock_item i ON i.id = p.item_id WHERE p.id = ? AND p.item_id = ? AND i.active")
            .params(packId, itemId).query((rs, n) -> new StockItems.PackRow(rs.getObject(1, UUID.class), rs.getString(2), rs.getInt(3))).optional()
            .orElseThrow(() -> new UserError("pack-not-found", "That pack is not one of this item's packs, or the item is switched off."));
    }

    private String itemName(UUID itemId) { return jdbc.sql("SELECT name FROM stock_item WHERE id = ?").param(itemId).query(String.class).single(); }

    private String number(UUID tenant, UUID branch, String series, String prefix) {
        numbers.ensure(tenant, branch, series, prefix);
        return numbers.next(tenant, branch, series, today()).toString();
    }

    /** Paise with up to 4 decimals as rupees with 2 to 6 decimals: 425.0000 → "4.25", 333.3333 → "3.333333". */
    static String costRupees(BigDecimal paise) {
        BigDecimal r = paise.setScale(4, RoundingMode.HALF_UP).movePointLeft(2).stripTrailingZeros();
        return (r.scale() < 2 ? r.setScale(2) : r).toPlainString();
    }

    private static String esc(String s) { return HtmlUtils.htmlEscape(s, "UTF-8"); }
    private Timestamp now() { return Timestamp.from(clock.instant()); }
    private LocalDate today() { return new IstClock(clock).today(); }
    private static String blank(String s) { return s == null || s.isBlank() ? null : s.strip(); }

    private static void requireRead(CurrentUser user, UUID branch) {
        for (Permission p : List.of(Permission.STOCK_READ, Permission.DISPENSE, Permission.STOCK_ADJUST)) if (Access.can(user, p, branch)) return;
        Access.require(user, Permission.DRUG_MANAGE, branch);
    }

    private static void requireSupplierManage(CurrentUser user, UUID branch) {
        if (!Access.can(user, Permission.STOCK_ADJUST, branch)) Access.require(user, Permission.DRUG_MANAGE, branch);
    }
}
