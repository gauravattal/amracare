package in.amracare.pharmacy;

import in.amracare.audit.AuditLog;
import in.amracare.formulary.DrugDtos.DrugForm;
import in.amracare.formulary.DrugFacts;
import in.amracare.formulary.Formulary;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.pharmacy.StockDtos.*;
import in.amracare.shared.Ids;
import in.amracare.shared.IstClock;
import in.amracare.shared.Money;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;

/**
 * DEV-034 the pharmacy's item master (handbook 9q): stock items with packs and batches, and stock locations per
 * branch. Reading: STOCK_READ, DISPENSE, STOCK_ADJUST or DRUG_MANAGE. Items, packs and locations: DRUG_MANAGE
 * (pharmacist, admin, owner). Batches: DRUG_MANAGE or STOCK_ADJUST. Nothing is deleted (switch off instead); a
 * batch never changes, and an item's base unit is fixed once it exists, since every stored quantity is in it.
 */
@Service
public class StockItems {
    private final JdbcClient jdbc;
    private final Formulary formulary;
    private final AuditLog audit;
    private final Clock clock;

    StockItems(JdbcClient jdbc, Formulary formulary, AuditLog audit, Clock clock) {
        this.jdbc = jdbc; this.formulary = formulary; this.audit = audit; this.clock = clock;
    }

    @Transactional
    public List<StockItem> search(CurrentUser user, UUID branch, String q, boolean includeInactive, int limit) {
        requireRead(user, branch);
        TenantScope.apply(jdbc, user.tenantId());
        String like = "%" + (q == null ? "" : q.strip().toLowerCase(Locale.ROOT).replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")) + "%";
        return jdbc.sql("""
                SELECT id FROM stock_item WHERE (? OR active) AND lower(name) LIKE ?
                ORDER BY lower(name) LIKE ? DESC, lower(name) LIMIT ?""")
            .params(includeInactive, like, like.substring(1), Math.max(1, Math.min(limit, 200))).query(UUID.class).list()
            .stream().map(this::item).toList();
    }

    @Transactional
    public StockItem get(CurrentUser user, UUID branch, UUID id) {
        requireRead(user, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return find(id);
    }

    @Transactional
    public Optional<StockItem> byBarcode(CurrentUser user, UUID branch, String barcode) {
        requireRead(user, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return jdbc.sql("SELECT item_id FROM stock_pack WHERE barcode = ?").param(barcode).query(UUID.class).optional().map(this::item);
    }

    @Transactional
    public StockItem create(CurrentUser user, UUID branch, StockItemInput in) {
        Access.require(user, Permission.DRUG_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        if (in.packs() == null || in.packs().isEmpty()) throw new UserError("pack-required", "Give the item at least one pack.");
        if ((in.kind() == ItemKind.MEDICINE) != (in.drugId() != null))
            throw new UserError("medicine-needs-drug", "A medicine is made from the hospital's medicine list; other items have no medicine.");
        if (in.drugId() != null && formulary.facts(user.tenantId(), List.of(in.drugId())).isEmpty())
            throw new UserError("drug-not-found", "That medicine is not in the list.");
        TenantScope.apply(jdbc, user.tenantId());
        UUID id = Ids.newId();
        insertItem(user.tenantId(), id, in, user.userId());
        for (PackInput p : in.packs()) insertPack(user.tenantId(), id, p, user.userId());
        audit.record("stock.item_added", "stock_item", id, branch, Map.of("name", in.name().strip()));
        return item(id);
    }

    @Transactional
    public StockItem update(CurrentUser user, UUID branch, UUID id, StockItemInput in) {
        Access.require(user, Permission.DRUG_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        StockItem before = find(id);
        if (in.version() == null || !in.version().equals(before.version()))
            throw new UserError("stock-item-changed", "Someone else changed this item just now. Look at it again and retry.");
        if (in.baseUnit() != before.baseUnit()) throw new UserError("base-unit-fixed", "An item's base unit cannot change: every quantity is kept in it.");
        if (in.kind() != before.kind() || !Objects.equals(in.drugId(), before.drugId()))
            throw new UserError("item-kind-fixed", "An item's kind and medicine cannot change. Add a new item instead.");
        try {
            jdbc.sql("""
                UPDATE stock_item SET name = ?, allow_loose = ?, schedule = ?, hsn_code = ?, gst_rate = ?, active = ?, version = version + 1,
                                      updated_at = ?, updated_by = ? WHERE id = ? AND version = ?""")
                .params(in.name().strip(), in.allowLoose(), (in.schedule() == null ? Schedule.NONE : in.schedule()).name(), in.hsnCode(), in.gstRate(),
                    in.active() == null ? before.active() : in.active(), Timestamp.from(clock.instant()), user.userId(), id, before.version()).update();
        } catch (DuplicateKeyException e) {
            throw new UserError("stock-item-exists", "An item with this name is already in the list.");
        }
        audit.record("stock.item_changed", "stock_item", id, branch, Map.of("name", in.name().strip()));
        return item(id);
    }

    @Transactional
    public StockItem addPack(CurrentUser user, UUID branch, UUID itemId, PackInput in) {
        Access.require(user, Permission.DRUG_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        find(itemId);
        insertPack(user.tenantId(), itemId, in, user.userId());
        audit.record("stock.pack_added", "stock_item", itemId, branch, Map.of("pack", in.name().strip(), "units", in.units()));
        return item(itemId);
    }

    @Transactional
    public StockItem updatePack(CurrentUser user, UUID branch, UUID packId, PackUpdate in) {
        Access.require(user, Permission.DRUG_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        UUID itemId = jdbc.sql("SELECT item_id FROM stock_pack WHERE id = ?").param(packId).query(UUID.class).optional()
            .orElseThrow(() -> new UserError("pack-not-found", "That pack was not found."));
        if (!in.active() && jdbc.sql("SELECT count(*) FROM stock_pack WHERE item_id = ? AND active AND id <> ?").params(itemId, packId)
                .query(Integer.class).single() == 0)
            throw new UserError("last-pack", "An item needs at least one pack in use.");
        try {
            jdbc.sql("UPDATE stock_pack SET name = ?, barcode = ?, active = ? WHERE id = ?").params(in.name().strip(), blank(in.barcode()), in.active(), packId).update();
        } catch (DuplicateKeyException e) {
            throw new UserError("barcode-exists", "Another pack already has this barcode.");
        }
        audit.record("stock.pack_changed", "stock_item", itemId, branch, Map.of("pack", in.name().strip(), "active", in.active()));
        return item(itemId);
    }

    @Transactional
    public StockItem addBatch(CurrentUser user, UUID branch, UUID itemId, BatchInput in) {
        if (!Access.can(user, Permission.STOCK_ADJUST, branch)) Access.require(user, Permission.DRUG_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        StockItem it = find(itemId);
        if (it.packs().stream().noneMatch(p -> p.id().equals(in.mrpPackId()))) throw new UserError("pack-not-found", "That pack is not one of this item's packs.");
        LocalDate expiry = YearMonth.parse(in.expiry()).atEndOfMonth();
        if (expiry.isBefore(today())) throw new UserError("batch-expired", "This batch has already expired.");
        UUID id = Ids.newId();
        try {
            jdbc.sql("""
                INSERT INTO stock_batch (id, tenant_id, item_id, batch_no, expiry_date, mrp_paise, mrp_pack_id, manufacturer, created_at, created_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(id, user.tenantId(), itemId, in.batchNo().strip().toUpperCase(Locale.ROOT), expiry, Money.parse(in.mrp()).paise(), in.mrpPackId(),
                    blank(in.manufacturer()), Timestamp.from(clock.instant()), user.userId()).update();
        } catch (DuplicateKeyException e) {
            throw new UserError("batch-exists", "This item already has a batch with this number.");
        }
        audit.record("stock.batch_added", "stock_item", itemId, branch, Map.of("batch", in.batchNo().strip().toUpperCase(Locale.ROOT), "mrp", in.mrp()));
        return item(itemId);
    }

    /**
     * DEV-035 for a goods receipt: the item's batch with this number, made if new. An existing batch is used only when
     * its expiry month and MRP match the invoice (EC-27: one MRP per batch; batches never change).
     */
    UUID batchFor(UUID tenant, UUID itemId, String batchNo, YearMonth expiryMonth, Money mrp, UUID mrpPackId, String manufacturer, String by) {
        String no = batchNo.strip().toUpperCase(Locale.ROOT);
        LocalDate expiry = expiryMonth.atEndOfMonth();
        record Old(UUID id, LocalDate expiry, long mrp, UUID pack) {}
        var old = jdbc.sql("SELECT id, expiry_date, mrp_paise, mrp_pack_id FROM stock_batch WHERE item_id = ? AND upper(batch_no) = ?").params(itemId, no)
            .query((rs, n) -> new Old(rs.getObject(1, UUID.class), rs.getObject(2, LocalDate.class), rs.getLong(3), rs.getObject(4, UUID.class))).optional();
        if (old.isPresent()) {
            Old o = old.get();
            if (!o.expiry().equals(expiry)) throw new UserError("batch-expiry-differs", "Batch " + no + " is already recorded with expiry " + YearMonth.from(o.expiry()) + ".");
            if (o.mrp() != mrp.paise() || !o.pack().equals(mrpPackId))
                throw new UserError("batch-mrp-differs", "Batch " + no + " is already recorded with another MRP. A different MRP needs its own batch.");
            return o.id();
        }
        if (expiry.isBefore(today())) throw new UserError("batch-expired", "Batch " + no + " has already expired.");
        boolean packOk = jdbc.sql("SELECT count(*) FROM stock_pack WHERE id = ? AND item_id = ?").params(mrpPackId, itemId).query(Long.class).single() == 1;
        if (!packOk) throw new UserError("pack-not-found", "That pack is not one of this item's packs.");
        UUID id = Ids.newId();
        jdbc.sql("""
            INSERT INTO stock_batch (id, tenant_id, item_id, batch_no, expiry_date, mrp_paise, mrp_pack_id, manufacturer, created_at, created_by)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
            .params(id, tenant, itemId, no, expiry, mrp.paise(), mrpPackId, blank(manufacturer), Timestamp.from(clock.instant()), by).update();
        return id;
    }

    /** DEV-034 done-when: qty of a pack (or base units) in base units, as packs and loose units, and with a batch, the price. */
    @Transactional
    public Conversion convert(CurrentUser user, UUID branch, UUID itemId, long qty, UUID packId, UUID batchId) {
        requireRead(user, branch);
        TenantScope.apply(jdbc, user.tenantId());
        StockItem it = find(itemId);
        if (qty < 0 || qty > 10_000_000) throw new UserError("bad-quantity", "Give a quantity from 0 to 1,00,00,000.");
        List<PackMath.Pack> packs = it.packs().stream().filter(Pack::active).map(p -> new PackMath.Pack(p.name(), p.units())).toList();
        long units = qty;
        if (packId != null) {
            Pack p = it.packs().stream().filter(x -> x.id().equals(packId)).findFirst()
                .orElseThrow(() -> new UserError("pack-not-found", "That pack is not one of this item's packs."));
            units = PackMath.toUnits(qty, new PackMath.Pack(p.name(), p.units()));
        }
        var parts = PackMath.breakdown(units, packs).stream().map(x -> new ConversionPart(x.pack() == null ? null : x.pack().name(), x.count())).toList();
        String price = null, unitPrice = null;
        if (batchId != null) {
            Batch b = it.batches().stream().filter(x -> x.id().equals(batchId)).findFirst()
                .orElseThrow(() -> new UserError("batch-not-found", "That batch is not one of this item's batches."));
            int mrpUnits = it.packs().stream().filter(p -> p.id().equals(b.mrpPackId())).findFirst().orElseThrow().units();
            Money mrp = Money.parse(b.mrp());
            price = rupees(PackMath.price(units, mrp, mrpUnits));
            unitPrice = rupees(PackMath.unitPrice(mrp, mrpUnits));
        }
        return new Conversion(units, parts, PackMath.whole(units, it.allowLoose(), packs), price, unitPrice);
    }

    /** Makes a stock item, with the usual packs, for every medicine in the list that has none yet. */
    @Transactional
    public FromMedicinesResult addFromMedicines(CurrentUser user, UUID branch) {
        Access.require(user, Permission.DRUG_MANAGE, branch);
        var r = importFromMedicines(user.tenantId(), user.userId());
        audit.record("stock.items_from_medicines", "stock_item", null, branch, Map.of("added", r.added()));
        return r;
    }

    /** For the demo seed and onboarding: no permission check. HSN 3004 and 5% GST for medicines are defaults to check. */
    @Transactional
    public FromMedicinesResult importFromMedicines(UUID tenantId, String by) {
        int added = 0, there = 0;
        for (DrugFacts d : formulary.allActive(tenantId)) {
            TenantScope.apply(jdbc, tenantId);
            if (jdbc.sql("SELECT count(*) FROM stock_item WHERE drug_id = ?").param(d.id()).query(Integer.class).single() > 0) { there++; continue; }
            var shape = shape(d.form());
            String name = d.label();
            if (jdbc.sql("SELECT count(*) FROM stock_item WHERE lower(name) = lower(?)").param(name).query(Integer.class).single() > 0) { there++; continue; }
            UUID id = Ids.newId();
            insertItem(tenantId, id, new StockItemInput(d.id(), name, ItemKind.MEDICINE, shape.unit(), shape.loose(), Schedule.NONE, "3004",
                new BigDecimal("5"), null, null, shape.packs()), by);
            for (PackInput p : shape.packs()) insertPack(tenantId, id, p, by);
            added++;
        }
        return new FromMedicinesResult(added, there);
    }

    record Shape(BaseUnit unit, boolean loose, List<PackInput> packs) {}

    static Shape shape(DrugForm form) {
        return switch (form) {
            case TABLET -> new Shape(BaseUnit.TABLET, true, List.of(new PackInput("Strip", 10, null), new PackInput("Box", 100, null)));
            case CAPSULE -> new Shape(BaseUnit.CAPSULE, true, List.of(new PackInput("Strip", 10, null), new PackInput("Box", 100, null)));
            case SYRUP, DROPS -> new Shape(BaseUnit.BOTTLE, false, List.of(new PackInput("Bottle", 1, null)));
            case INJECTION -> new Shape(BaseUnit.VIAL, false, List.of(new PackInput("Vial", 1, null), new PackInput("Box", 10, null)));
            case INHALER -> new Shape(BaseUnit.INHALER, false, List.of(new PackInput("Inhaler", 1, null)));
            case CREAM -> new Shape(BaseUnit.TUBE, false, List.of(new PackInput("Tube", 1, null)));
            case SACHET -> new Shape(BaseUnit.SACHET, true, List.of(new PackInput("Sachet", 1, null), new PackInput("Box", 10, null)));
            case OTHER -> new Shape(BaseUnit.PIECE, true, List.of(new PackInput("Piece", 1, null)));
        };
    }

    // ---------------------------------------------------------------- locations

    @Transactional
    public List<Location> locations(CurrentUser user, UUID branch, boolean includeInactive) {
        requireRead(user, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return jdbc.sql("SELECT * FROM stock_location WHERE facility_id = ? AND (? OR active) ORDER BY kind, lower(name)").params(branch, includeInactive)
            .query((rs, n) -> location(rs)).list();
    }

    @Transactional
    public Location addLocation(CurrentUser user, UUID branch, LocationInput in) {
        Access.require(user, Permission.DRUG_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        UUID id = Ids.newId();
        try {
            jdbc.sql("INSERT INTO stock_location (id, tenant_id, facility_id, name, kind, created_at, created_by) VALUES (?, ?, ?, ?, ?, ?, ?)")
                .params(id, user.tenantId(), branch, in.name().strip(), in.kind().name(), Timestamp.from(clock.instant()), user.userId()).update();
        } catch (DuplicateKeyException e) {
            throw new UserError("location-exists", "This branch already has a location with this name.");
        }
        audit.record("stock.location_added", "stock_location", id, branch, Map.of("name", in.name().strip()));
        return jdbc.sql("SELECT * FROM stock_location WHERE id = ?").param(id).query((rs, n) -> location(rs)).single();
    }

    @Transactional
    public Location updateLocation(CurrentUser user, UUID branch, UUID id, LocationInput in) {
        TenantScope.apply(jdbc, user.tenantId());
        Location before = jdbc.sql("SELECT * FROM stock_location WHERE id = ?").param(id).query((rs, n) -> location(rs)).optional()
            .orElseThrow(() -> new UserError("location-not-found", "That location was not found."));
        Access.require(user, Permission.DRUG_MANAGE, before.facilityId());
        if (in.version() == null || !in.version().equals(before.version()))
            throw new UserError("location-changed", "Someone else changed this location just now. Look at it again and retry.");
        try {
            jdbc.sql("UPDATE stock_location SET name = ?, kind = ?, active = ?, version = version + 1, updated_at = ?, updated_by = ? WHERE id = ? AND version = ?")
                .params(in.name().strip(), in.kind().name(), in.active() == null ? before.active() : in.active(), Timestamp.from(clock.instant()),
                    user.userId(), id, before.version()).update();
        } catch (DuplicateKeyException e) {
            throw new UserError("location-exists", "This branch already has a location with this name.");
        }
        audit.record("stock.location_changed", "stock_location", id, before.facilityId(), Map.of("name", in.name().strip()));
        return jdbc.sql("SELECT * FROM stock_location WHERE id = ?").param(id).query((rs, n) -> location(rs)).single();
    }

    // ---------------------------------------------------------------- helpers

    private void insertItem(UUID tenantId, UUID id, StockItemInput in, String by) {
        try {
            jdbc.sql("""
                INSERT INTO stock_item (id, tenant_id, drug_id, name, kind, base_unit, allow_loose, schedule, hsn_code, gst_rate, created_at, created_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(id, tenantId, in.drugId(), in.name().strip(), in.kind().name(), in.baseUnit().name(), in.allowLoose(),
                    (in.schedule() == null ? Schedule.NONE : in.schedule()).name(), in.hsnCode(), in.gstRate(), Timestamp.from(clock.instant()), by).update();
        } catch (DuplicateKeyException e) {
            throw new UserError("stock-item-exists", "An item with this name, or for this medicine, is already in the list.");
        }
    }

    private void insertPack(UUID tenantId, UUID itemId, PackInput p, String by) {
        try {
            jdbc.sql("INSERT INTO stock_pack (id, tenant_id, item_id, name, units, barcode, created_at, created_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?)")
                .params(Ids.newId(), tenantId, itemId, p.name().strip(), p.units(), blank(p.barcode()), Timestamp.from(clock.instant()), by).update();
        } catch (DuplicateKeyException e) {
            throw new UserError("pack-exists", "This item already has a pack of that size, or another pack has this barcode.");
        }
    }

    private StockItem find(UUID id) {
        if (jdbc.sql("SELECT count(*) FROM stock_item WHERE id = ?").param(id).query(Integer.class).single() == 0)
            throw new UserError("stock-item-not-found", "That item was not found.");
        return item(id);
    }

    private StockItem item(UUID id) {
        LocalDate today = today();
        List<Pack> packs = jdbc.sql("SELECT * FROM stock_pack WHERE item_id = ? ORDER BY units").param(id)
            .query((rs, n) -> new Pack(rs.getObject("id", UUID.class), rs.getString("name"), rs.getInt("units"), rs.getString("barcode"), rs.getBoolean("active"))).list();
        Map<UUID, Pack> byId = new HashMap<>();
        packs.forEach(p -> byId.put(p.id(), p));
        List<Batch> batches = jdbc.sql("SELECT * FROM stock_batch WHERE item_id = ? ORDER BY expiry_date, batch_no").param(id)
            .query((rs, n) -> {
                Pack p = byId.get(rs.getObject("mrp_pack_id", UUID.class));
                Money mrp = new Money(rs.getLong("mrp_paise"));
                LocalDate exp = rs.getObject("expiry_date", LocalDate.class);
                return new Batch(rs.getObject("id", UUID.class), rs.getString("batch_no"), exp, YearMonth.from(exp).toString(), rupees(mrp), p.id(), p.name(),
                    rupees(PackMath.unitPrice(mrp, p.units())), rs.getString("manufacturer"), exp.isBefore(today));
            }).list();
        return jdbc.sql("SELECT * FROM stock_item WHERE id = ?").param(id).query((rs, n) -> new StockItem(rs.getObject("id", UUID.class),
            rs.getObject("drug_id", UUID.class), rs.getString("name"), ItemKind.valueOf(rs.getString("kind")), BaseUnit.valueOf(rs.getString("base_unit")),
            rs.getBoolean("allow_loose"), Schedule.valueOf(rs.getString("schedule")), rs.getString("hsn_code"), rs.getBigDecimal("gst_rate").stripTrailingZeros(),
            rs.getBoolean("active"), rs.getInt("version"), packs, batches)).single();
    }

    private static Location location(ResultSet rs) throws SQLException {
        return new Location(rs.getObject("id", UUID.class), rs.getObject("facility_id", UUID.class), rs.getString("name"),
            LocationKind.valueOf(rs.getString("kind")), rs.getBoolean("active"), rs.getInt("version"));
    }

    /** A pack's id, name and size, for purchases. */
    record PackRow(UUID id, String name, int units) {}

    static String rupees(Money m) { return BigDecimal.valueOf(m.paise(), 2).toPlainString(); }

    private LocalDate today() { return new IstClock(clock).today(); }

    private static String blank(String s) { return s == null || s.isBlank() ? null : s.strip(); }

    private static void requireRead(CurrentUser user, UUID branch) {
        for (Permission p : List.of(Permission.STOCK_READ, Permission.DISPENSE, Permission.STOCK_ADJUST))
            if (Access.can(user, p, branch)) return;
        Access.require(user, Permission.DRUG_MANAGE, branch);
    }
}
