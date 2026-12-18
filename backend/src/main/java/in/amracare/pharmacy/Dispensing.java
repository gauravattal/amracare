package in.amracare.pharmacy;

import in.amracare.audit.AuditLog;
import in.amracare.clinical.PrescriptionSigned;
import in.amracare.clinical.RxForDispensing;
import in.amracare.formulary.DrugFacts;
import in.amracare.formulary.Formulary;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.identity.StaffNames;
import in.amracare.numbering.NumberSeries;
import in.amracare.pharmacy.DispenseDtos.*;
import in.amracare.pharmacy.LedgerDtos.Kind;
import in.amracare.pharmacy.LedgerDtos.Movement;
import in.amracare.pharmacy.StockDtos.BaseUnit;
import in.amracare.pharmacy.StockDtos.ConversionPart;
import in.amracare.shared.Ids;
import in.amracare.shared.IstClock;
import in.amracare.shared.Money;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.HtmlUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;

/**
 * DEV-037 dispensing (handbook 9t). The pharmacist gives medicines against the newest signed version of a prescription
 * (EC-19: an older version is refused; a revision after dispensing raises an alert), scanning or choosing a batch or
 * taking the soonest expiry. Expired and recalled batches and quarantine stock are never given (EC-24); loose units only
 * where the item allows and every line priced from its batch's MRP, prorated and rounded down (EC-25, EC-27). Schedule
 * H, H1 and X items need a prescription line; another medicine needs a reason and the same ingredients. H1 lines make
 * the Schedule H1 register. Recalls and expired stock go to the branch's quarantine location; write-offs need someone
 * else's approval (STOCK_APPROVE).
 */
@Service
public class Dispensing {
    private static final Set<String> NEEDS_RX = Set.of("H", "H1", "X");
    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final Clock clock;
    private final NumberSeries numbers;
    private final StockLedger ledger;
    private final RxForDispensing rxs;
    private final Formulary formulary;

    Dispensing(JdbcClient jdbc, AuditLog audit, Clock clock, NumberSeries numbers, StockLedger ledger, RxForDispensing rxs, Formulary formulary) {
        this.jdbc = jdbc; this.audit = audit; this.clock = clock; this.numbers = numbers; this.ledger = ledger; this.rxs = rxs; this.formulary = formulary;
    }

    // ---------------------------------------------------------------- the queue

    /** Prescriptions signed at the branch on a day (India time), newest first, with what has been given for each line. */
    @Transactional
    public List<RxToDispense> queue(CurrentUser user, UUID branch, LocalDate day) {
        requireDispense(user, branch);
        UUID tenant = user.tenantId();
        Instant from = day.atStartOfDay(IstClock.IST).toInstant(), to = day.plusDays(1).atStartOfDay(IstClock.IST).toInstant();
        List<RxToDispense> out = new ArrayList<>();
        for (UUID id : rxs.signedBetween(tenant, branch, from, to)) rxs.latestSigned(tenant, id).ifPresent(rx -> out.add(toDispense(tenant, rx)));
        return out;
    }

    @Transactional
    public RxToDispense forPrescription(CurrentUser user, UUID branch, UUID prescriptionId) {
        requireDispense(user, branch);
        var rx = rxs.latestSigned(user.tenantId(), prescriptionId).orElseThrow(() -> new UserError("prescription-not-found", "No signed prescription was found."));
        return toDispense(user.tenantId(), rx);
    }

    private RxToDispense toDispense(UUID tenant, RxForDispensing.Rx rx) {
        TenantScope.apply(jdbc, tenant);
        Integer dispensedVersion = dispensedVersion(rx.prescriptionId());
        Map<Integer, Long> given = new HashMap<>();
        jdbc.sql("""
                SELECT l.rx_line, sum(l.qty_units) FROM dispensation_line l JOIN dispensation d ON d.id = l.dispensation_id
                 WHERE d.prescription_id = ? AND l.rx_line IS NOT NULL GROUP BY l.rx_line""").param(rx.prescriptionId())
            .query((rs, n) -> given.put(rs.getInt(1), rs.getLong(2))).list();
        List<RxLine> lines = new ArrayList<>();
        for (var i : rx.items()) {
            record Si(UUID id, String name, BaseUnit unit, boolean loose, int smallest) {}
            Si si = jdbc.sql("""
                    SELECT i.id, i.name, i.base_unit, i.allow_loose, (SELECT min(units) FROM stock_pack p WHERE p.item_id = i.id AND p.active) AS smallest
                      FROM stock_item i WHERE i.drug_id = ? AND i.active""").param(i.drugId())
                .query((rs, n) -> new Si(rs.getObject(1, UUID.class), rs.getString(2), BaseUnit.valueOf(rs.getString(3)), rs.getBoolean(4), rs.getInt(5))).optional().orElse(null);
            Long suggested = si == null ? null : suggest(i, si.unit(), si.loose(), si.smallest());
            lines.add(new RxLine(i.line(), i.drugId(), i.drugName(), i.form(), i.strength(), i.dose(), i.doseUnit(), i.frequency(), i.durationDays(),
                i.instructions(), si == null ? null : si.id(), si == null ? null : si.name(), si == null ? null : si.unit(), si == null ? null : si.loose(),
                suggested, given.getOrDefault(i.line(), 0L)));
        }
        return new RxToDispense(rx.prescriptionId(), rx.version(), rx.signedAt(), rx.reason(), rx.patientId(), rx.patientName(), rx.patientNumber(),
            rx.doctorName(), dispensedVersion, dispensedVersion != null && dispensedVersion < rx.version(), lines);
    }

    /** Tablets or capsules for the whole course, rounded up (to whole packs when the item is not sold loose). */
    static Long suggest(RxForDispensing.Item i, BaseUnit unit, boolean loose, int smallestPack) {
        if (!i.doseUnit().equals(unit.name())) return null;
        BigDecimal perDose = i.dose();
        BigDecimal total = switch (i.frequency()) {
            case "STAT" -> perDose;
            case "SOS" -> null;
            case "WEEKLY" -> i.durationDays() == null ? null : perDose.multiply(BigDecimal.valueOf((i.durationDays() + 6) / 7));
            default -> {
                int perDay = switch (i.frequency()) { case "BD" -> 2; case "TDS" -> 3; case "QID" -> 4; default -> 1; };
                yield i.durationDays() == null ? null : perDose.multiply(BigDecimal.valueOf((long) perDay * i.durationDays()));
            }
        };
        if (total == null) return null;
        long units = total.setScale(0, RoundingMode.CEILING).longValueExact();
        if (!loose && smallestPack > 1) units = (units + smallestPack - 1) / smallestPack * smallestPack;
        return units;
    }

    // ---------------------------------------------------------------- dispensing

    @Transactional
    public Dispensation dispense(CurrentUser user, UUID branch, DispenseInput in) {
        Access.require(user, Permission.DISPENSE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        UUID tenant = user.tenantId();
        StockLedger.Loc loc = ledger.location(in.locationId(), branch);
        RxForDispensing.Rx rx = null;
        if (in.prescriptionId() != null) {
            rx = rxs.latestSigned(tenant, in.prescriptionId()).orElseThrow(() -> new UserError("prescription-not-found", "No signed prescription was found."));
            TenantScope.apply(jdbc, tenant);
            if (in.version() == null || in.version() != rx.version())
                throw new UserError("rx-changed", "The doctor changed this prescription (now version " + rx.version() + "). Reload it and check before giving medicines.");
        } else if (in.version() != null) throw new UserError("bad-request", "A version needs its prescription.");
        Map<Integer, RxForDispensing.Item> rxLines = new HashMap<>();
        if (rx != null) for (var i : rx.items()) rxLines.put(i.line(), i);

        UUID id = Ids.newId(), group = Ids.newId();
        String by = user.userId(), byName = StaffNames.of(user);
        record Out(Integer rxLine, UUID itemId, String itemName, String schedule, Movement m, long price, UUID substituted, String substitutedName, String reason) {}
        List<Out> outs = new ArrayList<>();
        int seen = 0;
        for (DispenseLineInput l : in.lines()) {
            record It(String name, String schedule, UUID drugId, boolean active) {}
            It it = jdbc.sql("SELECT name, schedule, drug_id, active FROM stock_item WHERE id = ?").param(l.itemId())
                .query((rs, n) -> new It(rs.getString(1), rs.getString(2), rs.getObject(3, UUID.class), rs.getBoolean(4))).optional()
                .orElseThrow(() -> new UserError("stock-item-not-found", "That item was not found."));
            if (!it.active()) throw new UserError("stock-item-inactive", it.name() + " is switched off.");
            UUID substituted = null;
            String reason = null, substitutedName = null;
            if (l.rxLine() != null) {
                if (rx == null) throw new UserError("bad-request", "A prescription line needs its prescription.");
                var p = rxLines.get(l.rxLine());
                if (p == null) throw new UserError("rx-line-not-found", "The prescription has no line " + l.rxLine() + ".");
                if (!p.drugId().equals(it.drugId())) {
                    if (l.substitutionReason() == null || l.substitutionReason().isBlank())
                        throw new UserError("substitution-reason", it.name() + " is not the prescribed " + p.drugName() + ". Give the reason for the substitute.");
                    if (it.drugId() == null || !sameIngredients(tenant, p.drugId(), it.drugId()))
                        throw new UserError("substitute-differs", it.name() + " does not have the same ingredients and strength as " + p.drugName() + ".");
                    substituted = p.drugId();
                    substitutedName = p.drugName();
                    reason = l.substitutionReason().strip();
                }
            } else if (NEEDS_RX.contains(it.schedule())) {
                throw new UserError("rx-required", it.name() + " is Schedule " + it.schedule() + ": give it only against a prescription line.");
            }
            List<Movement> all = ledger.takeInternal(tenant, loc, l.itemId(), l.batchId(), l.qty(), Kind.DISPENSE, null, "dispense", id, group, by, byName);
            for (Movement m : all.subList(seen, all.size())) {
                long units = -m.qty();
                var mrp = jdbc.sql("SELECT b.mrp_paise, p.units FROM stock_batch b JOIN stock_pack p ON p.id = b.mrp_pack_id WHERE b.id = ?").param(m.batchId())
                    .query((rs, n) -> new long[]{rs.getLong(1), rs.getInt(2)}).single();
                long price = PackMath.price(units, new Money(mrp[0]), (int) mrp[1]).paise();   // EC-25: prorated, rounded down, never above MRP
                outs.add(new Out(l.rxLine(), l.itemId(), it.name(), it.schedule(), m, price, substituted, substitutedName, reason));
            }
            seen = all.size();
        }
        long total = outs.stream().mapToLong(Out::price).sum();
        String number = number(tenant, branch);
        jdbc.sql("""
            INSERT INTO dispensation (id, tenant_id, facility_id, number, prescription_id, prescription_version, patient_id, patient_name, patient_number,
                                      doctor_name, doctor_reg_no, location_id, total_paise, group_id, dispensed_at, dispensed_by, dispensed_name)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
            .params(id, tenant, branch, number, rx == null ? null : rx.prescriptionId(), rx == null ? null : rx.version(), rx == null ? null : rx.patientId(),
                rx == null ? null : rx.patientName(), rx == null ? null : rx.patientNumber(), rx == null ? null : rx.doctorName(),
                rx == null ? null : rx.doctorRegNo(), loc.id(), total, group, now(), by, byName).update();
        int lineNo = 0;
        for (Out o : outs)
            jdbc.sql("""
                INSERT INTO dispensation_line (id, tenant_id, dispensation_id, line_no, rx_line, item_id, item_name, schedule, batch_id, qty_units, price_paise,
                                               substituted_drug_id, substituted_name, substitution_reason) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(Ids.newId(), tenant, id, ++lineNo, o.rxLine(), o.itemId(), o.itemName(), o.schedule(), o.m().batchId(), -o.m().qty(), o.price(),
                    o.substituted(), o.substitutedName(), o.reason()).update();
        if (rx != null)   // dispensing the newest version is the re-check an alert asked for
            jdbc.sql("UPDATE dispense_alert SET resolved_at = ?, resolved_by = ?, resolved_name = ?, resolution = ? WHERE prescription_id = ? AND resolved_at IS NULL")
                .params(now(), by, byName, "Dispensed version " + rx.version(), rx.prescriptionId()).update();
        audit.record("pharmacy.dispensed", "dispensation", id, branch, Map.of("number", number, "lines", outs.size(), "total", StockItems.rupees(new Money(total)),
            "prescription", rx == null ? "none" : rx.prescriptionId() + " v" + rx.version()));
        return dispensation(id);
    }

    private boolean sameIngredients(UUID tenant, UUID a, UUID b) {
        Map<UUID, DrugFacts> f = formulary.facts(tenant, List.of(a, b));
        TenantScope.apply(jdbc, tenant);
        DrugFacts x = f.get(a), y = f.get(b);
        if (x == null || y == null) return false;
        Set<String> xi = new TreeSet<>(), yi = new TreeSet<>();
        x.ingredients().forEach(s -> xi.add(s.strip().toLowerCase(Locale.ROOT)));
        y.ingredients().forEach(s -> yi.add(s.strip().toLowerCase(Locale.ROOT)));
        return xi.equals(yi) && x.form() == y.form() && norm(x.strength()).equals(norm(y.strength()));
    }

    private static String norm(String s) { return s == null ? "" : s.replaceAll("\\s+", "").toLowerCase(Locale.ROOT); }

    @Transactional
    public List<Dispensation> recent(CurrentUser user, UUID branch, UUID prescriptionId) {
        requireDispense(user, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return jdbc.sql("SELECT id FROM dispensation WHERE facility_id = ? AND (?::uuid IS NULL OR prescription_id = ?) ORDER BY dispensed_at DESC, number DESC LIMIT 50")
            .params(branch, prescriptionId, prescriptionId).query(UUID.class).list().stream().map(this::dispensation).toList();
    }

    private Dispensation dispensation(UUID id) {
        var lines = jdbc.sql("""
                SELECT l.*, b.batch_no, b.expiry_date FROM dispensation_line l JOIN stock_batch b ON b.id = l.batch_id
                 WHERE l.dispensation_id = ? ORDER BY l.line_no""").param(id)
            .query((rs, n) -> {
                UUID item = rs.getObject("item_id", UUID.class);
                long qty = rs.getLong("qty_units");
                int rxLine = rs.getInt("rx_line");
                Integer rl = rs.wasNull() ? null : rxLine;
                return new DispensedLine(rs.getInt("line_no"), rl, item, rs.getString("item_name"), rs.getString("schedule"), rs.getObject("batch_id", UUID.class),
                    rs.getString("batch_no"), YearMonth.from(rs.getObject("expiry_date", LocalDate.class)).toString(), qty, parts(item, qty),
                    StockItems.rupees(new Money(rs.getLong("price_paise"))), rs.getString("substituted_name"), rs.getString("substitution_reason"));
            }).list();
        return jdbc.sql("SELECT d.*, l.name AS loc FROM dispensation d JOIN stock_location l ON l.id = d.location_id WHERE d.id = ?").param(id)
            .query((rs, n) -> {
                int v = rs.getInt("prescription_version");
                Integer version = rs.wasNull() ? null : v;
                return new Dispensation(id, rs.getString("number"), rs.getObject("prescription_id", UUID.class), version, rs.getString("patient_name"),
                    rs.getString("loc"), StockItems.rupees(new Money(rs.getLong("total_paise"))), rs.getTimestamp("dispensed_at").toInstant(),
                    rs.getString("dispensed_name"), lines);
            }).single();
    }

    private List<ConversionPart> parts(UUID itemId, long qty) {
        var packs = jdbc.sql("SELECT name, units FROM stock_pack WHERE item_id = ? AND active").param(itemId)
            .query((rs, n) -> new PackMath.Pack(rs.getString(1), rs.getInt(2))).list();
        return PackMath.breakdown(qty, packs).stream().map(p -> new ConversionPart(p.pack() == null ? null : p.pack().name(), p.count())).toList();
    }

    // ---------------------------------------------------------------- EC-19 alerts

    /** A prescription changed after it was dispensed: the pharmacy must check what was given against the new version. */
    @ApplicationModuleListener
    void onSigned(PrescriptionSigned e) {
        if (!e.revision()) return;
        TenantScope.apply(jdbc, e.tenantId());
        Integer dispensed = dispensedVersion(e.prescriptionId());
        if (dispensed == null || dispensed >= e.version()) return;
        jdbc.sql("""
            INSERT INTO dispense_alert (id, tenant_id, facility_id, prescription_id, new_version, dispensed_version, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?) ON CONFLICT (prescription_id, new_version) DO NOTHING""")
            .params(Ids.newId(), e.tenantId(), e.facilityId(), e.prescriptionId(), e.version(), dispensed, now()).update();
    }

    @Transactional
    public List<Alert> alerts(CurrentUser user, UUID branch) {
        requireDispense(user, branch);
        TenantScope.apply(jdbc, user.tenantId());
        record A(UUID id, UUID rx, int nv, int dv, Instant at) {}
        var open = jdbc.sql("SELECT * FROM dispense_alert WHERE facility_id = ? AND resolved_at IS NULL ORDER BY created_at DESC LIMIT 100").param(branch)
            .query((rs, n) -> new A(rs.getObject("id", UUID.class), rs.getObject("prescription_id", UUID.class), rs.getInt("new_version"),
                rs.getInt("dispensed_version"), rs.getTimestamp("created_at").toInstant())).list();
        List<Alert> out = new ArrayList<>();
        for (A a : open) {
            var rx = rxs.latestSigned(user.tenantId(), a.rx()).orElse(null);
            TenantScope.apply(jdbc, user.tenantId());
            out.add(new Alert(a.id(), a.rx(), rx == null ? "" : rx.patientName(), a.nv(), a.dv(), rx == null ? null : rx.reason(), a.at()));
        }
        return out;
    }

    @Transactional
    public void resolveAlert(CurrentUser user, UUID branch, UUID id, ResolveAlert in) {
        requireDispense(user, branch);
        TenantScope.apply(jdbc, user.tenantId());
        int n = jdbc.sql("UPDATE dispense_alert SET resolved_at = ?, resolved_by = ?, resolved_name = ?, resolution = ? WHERE id = ? AND facility_id = ? AND resolved_at IS NULL")
            .params(now(), user.userId(), StaffNames.of(user), in.note().strip(), id, branch).update();
        if (n == 0) throw new UserError("alert-not-found", "That alert was not found or is already checked.");
        audit.record("pharmacy.alert_checked", "dispense_alert", id, branch, Map.of("note", in.note().strip()));
    }

    // ---------------------------------------------------------------- Schedule H1 register

    @Transactional
    public List<H1Row> h1Register(CurrentUser user, UUID branch, LocalDate from, LocalDate to) {
        if (!Access.can(user, Permission.DISPENSE, branch) && !Access.can(user, Permission.STOCK_APPROVE, branch)) Access.require(user, Permission.DRUG_MANAGE, branch);
        if (to.isBefore(from) || from.plusDays(400).isBefore(to)) throw new UserError("bad-range", "Choose a range of up to 400 days.");
        TenantScope.apply(jdbc, user.tenantId());
        return jdbc.sql("""
                SELECT d.dispensed_at, d.number, d.patient_name, d.patient_number, d.doctor_name, d.doctor_reg_no, l.item_name, b.batch_no, l.qty_units
                  FROM dispensation_line l JOIN dispensation d ON d.id = l.dispensation_id JOIN stock_batch b ON b.id = l.batch_id
                 WHERE d.facility_id = ? AND l.schedule = 'H1' AND d.dispensed_at >= ? AND d.dispensed_at < ?
                 ORDER BY d.dispensed_at, d.number, l.line_no""")
            .params(branch, Timestamp.from(from.atStartOfDay(IstClock.IST).toInstant()), Timestamp.from(to.plusDays(1).atStartOfDay(IstClock.IST).toInstant()))
            .query((rs, n) -> new H1Row(LocalDate.ofInstant(rs.getTimestamp(1).toInstant(), IstClock.IST), rs.getString(2), rs.getString(3), rs.getString(4),
                rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8), rs.getLong(9))).list();
    }

    /** The register as a page to print (A4 landscape), every value escaped. */
    @Transactional
    public String h1RegisterPage(CurrentUser user, UUID branch, LocalDate from, LocalDate to) {
        var rows = h1Register(user, branch, from, to);
        String branchName = jdbc.sql("SELECT name FROM facility WHERE id = ?").param(branch).query(String.class).optional().orElse("");
        StringBuilder h = new StringBuilder("""
            <!DOCTYPE html><html lang="en"><head><meta charset="utf-8"><title>Schedule H1 register</title><style>
            @page { size: A4 landscape; margin: 10mm; } body { font-family: 'Noto Sans', Arial, sans-serif; font-size: 9pt; }
            table { border-collapse: collapse; width: 100%%; } th, td { border: 1px solid #555; padding: 2px 4px; text-align: left; vertical-align: top; }
            th { background: #eee; } h1 { font-size: 13pt; margin: 0 0 4px; }
            </style></head><body><h1>Schedule H1 register · %s</h1><p>%s to %s · %d entries</p>
            <table><thead><tr><th>Date</th><th>Bill no.</th><th>Patient</th><th>Prescriber</th><th>Reg. no.</th><th>Drug</th><th>Batch</th><th>Qty</th></tr></thead><tbody>
            """.formatted(esc(branchName), from, to, rows.size()));
        for (H1Row r : rows)
            h.append("<tr><td>").append(r.date()).append("</td><td>").append(esc(r.number())).append("</td><td>").append(esc(r.patientName()))
                .append(r.patientNumber() == null ? "" : " (" + esc(r.patientNumber()) + ")").append("</td><td>").append(esc(r.doctorName()))
                .append("</td><td>").append(r.doctorRegNo() == null ? "" : esc(r.doctorRegNo())).append("</td><td>").append(esc(r.itemName()))
                .append("</td><td>").append(esc(r.batchNo())).append("</td><td>").append(r.qty()).append("</td></tr>\n");
        return h.append("</tbody></table></body></html>\n").toString();
    }

    // ---------------------------------------------------------------- EC-24 recalls, quarantine, write-offs

    @Transactional
    public QuarantineResult recall(CurrentUser user, UUID branch, UUID batchId, RecallInput in) {
        Access.require(user, Permission.STOCK_ADJUST, branch);
        TenantScope.apply(jdbc, user.tenantId());
        StockLedger.Bat b = ledger.batch(batchId);
        try {
            jdbc.sql("INSERT INTO stock_batch_recall (id, tenant_id, batch_id, reason, recalled_at, recalled_by, recalled_name) VALUES (?, ?, ?, ?, ?, ?, ?)")
                .params(Ids.newId(), user.tenantId(), batchId, in.reason().strip(), now(), user.userId(), StaffNames.of(user)).update();
        } catch (DuplicateKeyException e) {
            throw new UserError("batch-recalled", "Batch " + b.batchNo() + " is already recalled.");
        }
        // every branch's stock of the batch goes to that branch's quarantine
        UUID group = Ids.newId();
        long units = 0;
        int places = 0;
        var where = jdbc.sql("SELECT b.location_id FROM stock_balance b JOIN stock_location l ON l.id = b.location_id WHERE b.batch_id = ? AND b.qty_units > 0 AND l.kind <> 'QUARANTINE' ORDER BY b.location_id")
            .param(batchId).query(UUID.class).list();
        for (UUID locId : where) {
            StockLedger.Loc from = ledger.location(locId, null);
            long n = ledger.quarantineInternal(user.tenantId(), from, quarantineOf(user.tenantId(), from.facilityId()), b, "Recalled: " + in.reason().strip(),
                group, user.userId(), StaffNames.of(user));
            if (n > 0) { units += n; places++; }
        }
        audit.record("stock.batch_recalled", "stock_batch", batchId, branch, Map.of("batch", b.batchNo(), "reason", in.reason().strip(), "units", units));
        return new QuarantineResult(places, units);
    }

    /** EC-24: every expired batch at the branch (outside quarantine) moves to quarantine. */
    @Transactional
    public QuarantineResult quarantineExpired(CurrentUser user, UUID branch) {
        Access.require(user, Permission.STOCK_ADJUST, branch);
        TenantScope.apply(jdbc, user.tenantId());
        record R(UUID loc, UUID batch) {}
        var rows = jdbc.sql("""
                SELECT b.location_id, b.batch_id FROM stock_balance b JOIN stock_location l ON l.id = b.location_id JOIN stock_batch sb ON sb.id = b.batch_id
                 WHERE l.facility_id = ? AND l.kind <> 'QUARANTINE' AND b.qty_units > 0 AND sb.expiry_date < ? ORDER BY b.location_id, b.batch_id""")
            .params(branch, today()).query((rs, n) -> new R(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class))).list();
        if (rows.isEmpty()) return new QuarantineResult(0, 0L);
        StockLedger.Loc q = quarantineOf(user.tenantId(), branch);
        UUID group = Ids.newId();
        long units = 0;
        for (R r : rows)
            units += ledger.quarantineInternal(user.tenantId(), ledger.location(r.loc(), branch), q, ledger.batch(r.batch()), "Expired", group, user.userId(), StaffNames.of(user));
        audit.record("stock.expired_quarantined", "facility", branch, branch, Map.of("batches", rows.size(), "units", units));
        return new QuarantineResult(rows.size(), units);
    }

    private StockLedger.Loc quarantineOf(UUID tenant, UUID facility) {
        UUID id = jdbc.sql("SELECT id FROM stock_location WHERE facility_id = ? AND kind = 'QUARANTINE' AND active ORDER BY created_at LIMIT 1").param(facility)
            .query(UUID.class).optional().orElse(null);
        if (id == null) {
            id = Ids.newId();
            jdbc.sql("""
                INSERT INTO stock_location (id, tenant_id, facility_id, name, kind, created_at, created_by)
                SELECT ?, ?, ?, ?, 'QUARANTINE', ?, 'system' WHERE NOT EXISTS (SELECT 1 FROM stock_location WHERE facility_id = ? AND lower(name) = lower(?))""")
                .params(id, tenant, facility, "Quarantine", now(), facility, "Quarantine").update();
            id = jdbc.sql("SELECT id FROM stock_location WHERE facility_id = ? AND kind = 'QUARANTINE' ORDER BY created_at LIMIT 1").param(facility).query(UUID.class)
                .optional().orElseThrow(() -> new UserError("quarantine-missing", "A location called Quarantine exists but is not a quarantine. Rename it first."));
        }
        return ledger.location(id, facility);
    }

    @Transactional
    public WriteOff requestWriteOff(CurrentUser user, UUID branch, WriteOffInput in) {
        Access.require(user, Permission.STOCK_ADJUST, branch);
        TenantScope.apply(jdbc, user.tenantId());
        StockLedger.Loc loc = ledger.location(in.locationId(), branch);
        StockLedger.Bat b = ledger.batch(in.batchId());
        long have = jdbc.sql("SELECT coalesce(max(qty_units), 0) FROM stock_balance WHERE location_id = ? AND batch_id = ?").params(loc.id(), b.id()).query(Long.class).single();
        if (have < in.qty()) throw new UserError("stock-insufficient", "Only " + have + " of batch " + b.batchNo() + " are here.");
        UUID id = Ids.newId();
        jdbc.sql("""
            INSERT INTO stock_write_off (id, tenant_id, facility_id, location_id, batch_id, qty_units, reason, requested_at, requested_by, requested_name, status)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'PENDING')""")
            .params(id, user.tenantId(), branch, loc.id(), b.id(), in.qty(), in.reason().strip(), now(), user.userId(), StaffNames.of(user)).update();
        audit.record("stock.write_off_requested", "stock_write_off", id, branch, Map.of("batch", b.batchNo(), "qty", in.qty(), "reason", in.reason().strip()));
        return writeOff(id);
    }

    @Transactional
    public WriteOff decide(CurrentUser user, UUID branch, UUID id, WriteOffDecision in) {
        Access.require(user, Permission.STOCK_APPROVE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        record W(UUID loc, UUID batch, long qty, String reason, String requestedBy, String status, UUID facility) {}
        W w = jdbc.sql("SELECT location_id, batch_id, qty_units, reason, requested_by, status, facility_id FROM stock_write_off WHERE id = ? FOR UPDATE").param(id)
            .query((rs, n) -> new W(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getLong(3), rs.getString(4), rs.getString(5), rs.getString(6),
                rs.getObject(7, UUID.class))).optional()
            .filter(x -> x.facility().equals(branch)).orElseThrow(() -> new UserError("write-off-not-found", "That write-off was not found at this branch."));
        if (!w.status().equals("PENDING")) throw new UserError("write-off-decided", "That write-off has already been decided.");
        if (w.requestedBy().equals(user.userId())) throw new UserError("approver-same-person", "Someone other than the person who asked must decide a write-off.");
        UUID group = null;
        if (in.approve()) {
            group = Ids.newId();
            ledger.writeOffInternal(user.tenantId(), ledger.location(w.loc(), branch), ledger.batch(w.batch()), w.qty(), "Write-off: " + w.reason(), id, group,
                user.userId(), StaffNames.of(user));
        }
        jdbc.sql("UPDATE stock_write_off SET status = ?, decided_at = ?, decided_by = ?, decided_name = ?, decision_note = ?, group_id = ? WHERE id = ?")
            .params(in.approve() ? "APPROVED" : "REJECTED", now(), user.userId(), StaffNames.of(user), in.note() == null || in.note().isBlank() ? null : in.note().strip(),
                group, id).update();
        audit.record(in.approve() ? "stock.write_off_approved" : "stock.write_off_rejected", "stock_write_off", id, branch, Map.of("qty", w.qty()));
        return writeOff(id);
    }

    @Transactional
    public List<WriteOff> writeOffs(CurrentUser user, UUID branch, boolean pendingOnly) {
        if (!Access.can(user, Permission.STOCK_ADJUST, branch)) Access.require(user, Permission.STOCK_APPROVE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return jdbc.sql("SELECT id FROM stock_write_off WHERE facility_id = ? AND (NOT ? OR status = 'PENDING') ORDER BY requested_at DESC LIMIT 100")
            .params(branch, pendingOnly).query(UUID.class).list().stream().map(this::writeOff).toList();
    }

    private WriteOff writeOff(UUID id) {
        return jdbc.sql("""
                SELECT w.*, l.name AS loc, b.batch_no, b.item_id, i.name AS item FROM stock_write_off w JOIN stock_location l ON l.id = w.location_id
                  JOIN stock_batch b ON b.id = w.batch_id JOIN stock_item i ON i.id = b.item_id WHERE w.id = ?""").param(id)
            .query((rs, n) -> new WriteOff(id, rs.getObject("location_id", UUID.class), rs.getString("loc"), rs.getObject("item_id", UUID.class), rs.getString("item"),
                rs.getObject("batch_id", UUID.class), rs.getString("batch_no"), rs.getLong("qty_units"), rs.getString("reason"),
                rs.getTimestamp("requested_at").toInstant(), rs.getString("requested_name"), WriteOffStatus.valueOf(rs.getString("status")),
                rs.getTimestamp("decided_at") == null ? null : rs.getTimestamp("decided_at").toInstant(), rs.getString("decided_name"),
                rs.getString("decision_note"))).single();
    }

    // ---------------------------------------------------------------- helpers

    /** The newest prescription version anything was dispensed for, or null. */
    private Integer dispensedVersion(UUID prescriptionId) {
        int v = jdbc.sql("SELECT coalesce(max(prescription_version), 0) FROM dispensation WHERE prescription_id = ?").param(prescriptionId).query(Integer.class).single();
        return v == 0 ? null : v;
    }

    private String number(UUID tenant, UUID branch) {
        numbers.ensure(tenant, branch, "dispense", "DSP");
        return numbers.next(tenant, branch, "dispense", today()).toString();
    }

    private static void requireDispense(CurrentUser user, UUID branch) {
        if (!Access.can(user, Permission.DISPENSE, branch)) Access.require(user, Permission.STOCK_ADJUST, branch);
    }

    private static String esc(String s) { return HtmlUtils.htmlEscape(s, "UTF-8"); }
    private Timestamp now() { return Timestamp.from(clock.instant()); }
    private LocalDate today() { return new IstClock(clock).today(); }
}
