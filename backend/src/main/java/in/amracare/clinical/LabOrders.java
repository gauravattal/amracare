package in.amracare.clinical;

import in.amracare.audit.AuditLog;
import in.amracare.clinical.LabDtos.*;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.identity.StaffNames;
import in.amracare.patient.PatientRegistry;
import in.amracare.shared.Ids;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.MessageDigest;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.util.*;

/**
 * DEV-033 lab and investigation orders on a visit, their results and the doctor's review (handbook 9p).
 * <ul>
 *   <li>The doctor (LAB_ORDER) orders tests from the hospital's list on a visit, and may cancel a test not yet
 *       resulted, with a reason.</li>
 *   <li>The lab desk (LAB_RESULT_UPLOAD: reception, nurses; doctors too) sees the branch's tests waiting for results and
 *       uploads each result as a PDF or a photo (JPEG, PNG; at most 10 MB; the type is read from the file itself), with
 *       an optional summary, "abnormal" and the report's date. Uploading again for a resulted test is a correction and
 *       needs a reason; the earlier result is kept.</li>
 *   <li>The doctor opens results, sees which wait for review, and marks each reviewed (once).</li>
 * </ul>
 * Results are part of the patient's record: the visit shows its orders, and {@link #patientResults} lists them all.
 * Reading results needs LAB_ORDER or PATIENT_READ_CLINICAL; opening a result file is audited.
 */
@Service
public class LabOrders {
    static final int MAX_FILE = 10 * 1024 * 1024;
    private final JdbcClient jdbc;
    private final Encounters encounters;
    private final LabCatalogue catalogue;
    private final PatientRegistry patients;
    private final AuditLog audit;
    private final Clock clock;

    LabOrders(JdbcClient jdbc, Encounters encounters, LabCatalogue catalogue, PatientRegistry patients, AuditLog audit, Clock clock) {
        this.jdbc = jdbc; this.encounters = encounters; this.catalogue = catalogue; this.patients = patients; this.audit = audit; this.clock = clock;
    }

    @Transactional
    public LabOrder order(CurrentUser user, UUID encounterId, NewLabOrder in) {
        TenantScope.apply(jdbc, user.tenantId());
        var e = encounters.head(encounterId);
        Access.require(user, Permission.LAB_ORDER, e.facilityId());
        if (new HashSet<>(in.testIds()).size() != in.testIds().size()) throw new UserError("lab-test-twice", "A test is on the order twice.");
        var tests = catalogue.byIds(in.testIds());
        for (UUID id : in.testIds()) {
            LabTest t = tests.get(id);
            if (t == null) throw new UserError("lab-test-not-found", "A test on the order is not in the hospital's list.");
            if (!t.active()) throw new UserError("lab-test-inactive", t.name() + " has been taken off the list.");
            boolean open = jdbc.sql("""
                    SELECT count(*) FROM lab_order_item i JOIN lab_order o ON o.id = i.order_id
                     WHERE o.encounter_id = ? AND i.test_id = ? AND i.status = 'ORDERED'""").params(encounterId, id).query(Integer.class).single() > 0;
            if (open) throw new UserError("lab-already-ordered", t.name() + " is already ordered for this visit and waiting for its result.");
        }
        UUID orderId = Ids.newId();
        Urgency urgency = in.urgency() == null ? Urgency.ROUTINE : in.urgency();
        jdbc.sql("""
            INSERT INTO lab_order (id, tenant_id, facility_id, encounter_id, patient_id, urgency, note, ordered_at, ordered_by, ordered_by_name)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
            .params(orderId, user.tenantId(), e.facilityId(), encounterId, e.patientId(), urgency.name(), blank(in.note()),
                Timestamp.from(clock.instant()), user.userId(), StaffNames.of(user)).update();
        for (UUID id : in.testIds()) {
            LabTest t = tests.get(id);
            jdbc.sql("INSERT INTO lab_order_item (id, tenant_id, order_id, test_id, test_name, category, status) VALUES (?, ?, ?, ?, ?, ?, 'ORDERED')")
                .params(Ids.newId(), user.tenantId(), orderId, id, t.name(), t.category().name()).update();
        }
        audit.record("lab.ordered", "lab_order", orderId, e.facilityId(), Map.of("patient", e.patientId().toString(),
            "tests", in.testIds().stream().map(id -> tests.get(id).code()).toList(), "urgency", urgency.name()));
        return orders(encounterId).stream().filter(o -> o.id().equals(orderId)).findFirst().orElseThrow();
    }

    @Transactional
    public LabItem cancel(CurrentUser user, UUID itemId, CancelLabItem in) {
        TenantScope.apply(jdbc, user.tenantId());
        var it = itemRow(itemId);
        Access.require(user, Permission.LAB_ORDER, it.facilityId());
        if (it.status() != ItemStatus.ORDERED) throw new UserError("lab-not-open", "Only a test still waiting for its result can be cancelled.");
        jdbc.sql("UPDATE lab_order_item SET status = 'CANCELLED', cancelled_at = ?, cancelled_by = ?, cancel_reason = ? WHERE id = ? AND status = 'ORDERED'")
            .params(Timestamp.from(clock.instant()), user.userId(), in.reason().strip(), itemId).update();
        audit.record("lab.cancelled", "lab_order", it.orderId(), it.facilityId(), Map.of("item", itemId.toString(), "reason", in.reason().strip()));
        return item(itemId);
    }

    /** Saves a result file for an ordered test; a repeated upload id returns the first result (a retried upload). */
    @Transactional
    public LabItem upload(CurrentUser user, UUID itemId, String uploadId, byte[] file, String fileName, String summary, boolean abnormal,
                          LocalDate reportedOn, String correctionReason) {
        TenantScope.apply(jdbc, user.tenantId());
        var it = itemRow(itemId);
        if (!Access.can(user, Permission.LAB_ORDER, it.facilityId())) Access.require(user, Permission.LAB_RESULT_UPLOAD, it.facilityId());
        if (uploadId == null || !uploadId.matches("[A-Za-z0-9_-]{8,64}")) throw new UserError("bad-upload-id", "The upload needs an id of 8–64 letters, digits, - or _.");
        Optional<UUID> again = jdbc.sql("SELECT id FROM lab_result WHERE order_item_id = ? AND upload_id = ?").params(itemId, uploadId).query(UUID.class).optional();
        if (again.isPresent()) return item(itemId);
        if (it.status() == ItemStatus.CANCELLED) throw new UserError("lab-cancelled", "This test was cancelled.");
        if (file == null || file.length == 0) throw new UserError("lab-file-empty", "Choose the report file.");
        if (file.length > MAX_FILE) throw new UserError("lab-file-too-large", "The file is larger than 10 MB.");
        String type = contentType(file);
        if (type == null) throw new UserError("lab-file-type", "Upload a PDF, or a photo as JPEG or PNG.");
        if (reportedOn != null && reportedOn.isAfter(LocalDate.ofInstant(clock.instant(), in.amracare.shared.IstClock.IST)))
            throw new UserError("lab-date-future", "The report's date cannot be in the future.");
        UUID current = latestResult(itemId).orElse(null);
        String reason = blank(correctionReason);
        if (current != null && reason == null)
            throw new UserError("lab-correction-reason", "This test already has a result. Give a reason for the correction; the earlier result is kept.");
        if (current == null) reason = null;
        UUID id = Ids.newId();
        try {
            jdbc.sql("""
                INSERT INTO lab_result (id, tenant_id, order_item_id, patient_id, upload_id, content_type, file, file_name, sha256, summary, abnormal,
                                        reported_on, supersedes, correction_reason, uploaded_at, uploaded_by, uploaded_by_name)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(id, user.tenantId(), itemId, it.patientId(), uploadId, type, file, cleanName(fileName, type), sha256(file), blank(summary),
                    abnormal, reportedOn, current, reason, Timestamp.from(clock.instant()), user.userId(), StaffNames.of(user)).update();
        } catch (DuplicateKeyException e) {
            return item(itemId);   // the same upload at the same moment: saved once
        }
        if (it.status() == ItemStatus.ORDERED) jdbc.sql("UPDATE lab_order_item SET status = 'RESULTED' WHERE id = ?").param(itemId).update();
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("item", itemId.toString());
        details.put("type", type);
        details.put("abnormal", abnormal);
        if (reason != null) details.put("reason", reason);
        audit.record(reason == null ? "lab.result_uploaded" : "lab.result_corrected", "lab_result", id, it.facilityId(), details);
        return item(itemId);
    }

    /** DEV-096: a test's sample id: the last 10 hex digits of its id, in capitals (random, so unique in practice; checked on use). */
    public static String sampleId(UUID itemId) {
        String hex = itemId.toString().replace("-", "");
        return hex.substring(hex.length() - 10).toUpperCase(Locale.ROOT);
    }

    /** DEV-096: the open test with this sample id at the branch, if exactly one. The tenant is applied by the caller. */
    public Optional<UUID> itemBySample(UUID branch, String sample) {
        if (sample == null || !sample.strip().matches("[0-9A-Fa-f]{10}")) return Optional.empty();
        var ids = jdbc.sql("""
                SELECT i.id FROM lab_order_item i JOIN lab_order o ON o.id = i.order_id
                 WHERE o.facility_id = ? AND right(replace(i.id::text, '-', ''), 10) = lower(?) AND i.status <> 'CANCELLED'""")
            .params(branch, sample.strip()).query(UUID.class).list();
        return ids.size() == 1 ? Optional.of(ids.getFirst()) : Optional.empty();
    }

    /**
     * DEV-096: a result sent by a lab analyser, as a PDF made from its values. The tenant is applied by the caller, in its
     * transaction. A repeated upload id returns the first result; a second result for the test is a correction with the
     * reason given. Empty when the test is at another branch or cancelled.
     */
    public Optional<UUID> recordFromAnalyser(UUID tenant, UUID branch, UUID itemId, String uploadId, byte[] pdf, String summary, boolean abnormal,
                                             String by, String byName) {
        var it = itemRow(itemId);
        if (!it.facilityId().equals(branch) || it.status() == ItemStatus.CANCELLED) return Optional.empty();
        Optional<UUID> again = jdbc.sql("SELECT id FROM lab_result WHERE order_item_id = ? AND upload_id = ?").params(itemId, uploadId).query(UUID.class).optional();
        if (again.isPresent()) return again;
        UUID current = latestResult(itemId).orElse(null);
        UUID id = Ids.newId();
        jdbc.sql("""
            INSERT INTO lab_result (id, tenant_id, order_item_id, patient_id, upload_id, content_type, file, file_name, sha256, summary, abnormal,
                                    reported_on, supersedes, correction_reason, uploaded_at, uploaded_by, uploaded_by_name)
            VALUES (?, ?, ?, ?, ?, 'application/pdf', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
            .params(id, tenant, itemId, it.patientId(), uploadId, pdf, "analyser-" + sampleId(itemId) + ".pdf", sha256(pdf), summary, abnormal,
                LocalDate.ofInstant(clock.instant(), in.amracare.shared.IstClock.IST), current, current == null ? null : "Sent again by the analyser",
                Timestamp.from(clock.instant()), by, byName).update();
        if (it.status() == ItemStatus.ORDERED) jdbc.sql("UPDATE lab_order_item SET status = 'RESULTED' WHERE id = ?").param(itemId).update();
        audit.recordSystem(tenant, "lab-analyser", current == null ? "lab.result_uploaded" : "lab.result_corrected", "lab_result", id,
            Map.of("item", itemId.toString(), "type", "application/pdf", "abnormal", abnormal, "analyser", byName));
        return Optional.of(id);
    }

    public record ResultFile(byte[] file, String contentType, String fileName) {}

    @Transactional
    public ResultFile file(CurrentUser user, UUID resultId) {
        TenantScope.apply(jdbc, user.tenantId());
        record F(UUID item, byte[] file, String type, String name) {}
        F f = jdbc.sql("SELECT order_item_id, file, content_type, file_name FROM lab_result WHERE id = ?").param(resultId)
            .query((rs, n) -> new F(rs.getObject(1, UUID.class), rs.getBytes(2), rs.getString(3), rs.getString(4))).optional()
            .orElseThrow(() -> new UserError("lab-result-not-found", "That result was not found."));
        var it = itemRow(f.item());
        requireRead(user, it.facilityId());
        audit.record("lab.result_opened", "lab_result", resultId, it.facilityId(), Map.of("patient", it.patientId().toString()));
        audit.recordRead(it.patientId(), it.facilityId(), "lab-report", "treatment");   // DEV-093 (EC-09)
        return new ResultFile(f.file(), f.type(), f.name());
    }

    @Transactional
    public LabItem review(CurrentUser user, UUID resultId, ReviewLabResult in) {
        TenantScope.apply(jdbc, user.tenantId());
        UUID itemId = jdbc.sql("SELECT order_item_id FROM lab_result WHERE id = ?").param(resultId).query(UUID.class).optional()
            .orElseThrow(() -> new UserError("lab-result-not-found", "That result was not found."));
        var it = itemRow(itemId);
        Access.require(user, Permission.LAB_ORDER, it.facilityId());
        if (!latestResult(itemId).orElseThrow().equals(resultId))
            throw new UserError("lab-result-replaced", "This result was corrected; review the newest one.");
        try {
            jdbc.sql("""
                INSERT INTO lab_result_review (id, tenant_id, result_id, reviewed_at, reviewed_by, reviewed_by_name, comment)
                VALUES (?, ?, ?, ?, ?, ?, ?)""")
                .params(Ids.newId(), user.tenantId(), resultId, Timestamp.from(clock.instant()), user.userId(), StaffNames.of(user), blank(in.comment()))
                .update();
        } catch (DuplicateKeyException e) {
            throw new UserError("lab-already-reviewed", "This result is already reviewed.");
        }
        audit.record("lab.result_reviewed", "lab_result", resultId, it.facilityId(), Map.of("patient", it.patientId().toString()));
        return item(itemId);
    }

    @Transactional
    public List<LabOrder> forEncounter(CurrentUser user, UUID encounterId) {
        TenantScope.apply(jdbc, user.tenantId());
        var e = encounters.head(encounterId);
        requireRead(user, e.facilityId());
        return orders(encounterId);
    }

    /** The branch's tests waiting for a result, urgent first, then oldest first (the lab desk). */
    @Transactional
    public List<LabWork> pending(CurrentUser user, UUID branch) {
        if (!Access.can(user, Permission.LAB_ORDER, branch)) Access.require(user, Permission.LAB_RESULT_UPLOAD, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return work("i.status = 'ORDERED'", "o.urgency = 'URGENT' DESC, o.ordered_at", branch, user.tenantId());
    }

    /** The branch's results in force that no doctor has reviewed yet, abnormal first (the doctor's desk). */
    @Transactional
    public List<LabWork> toReview(CurrentUser user, UUID branch) {
        Access.require(user, Permission.LAB_ORDER, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return work("i.status = 'RESULTED' AND NOT EXISTS (SELECT 1 FROM lab_result_review rv WHERE rv.result_id = r.id)",
            "r.abnormal DESC, r.uploaded_at", branch, user.tenantId());
    }

    /** All of a patient's results in force, newest first (the patient's record). */
    @Transactional
    public List<LabWork> patientResults(CurrentUser user, UUID branch, UUID patientId) {
        if (!Access.can(user, Permission.LAB_ORDER, branch)) Access.require(user, Permission.PATIENT_READ_CLINICAL, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return work("i.status = 'RESULTED' AND o.patient_id = ?", "r.uploaded_at DESC", null, user.tenantId(), patientId);
    }

    // ---------------------------------------------------------------- helpers

    private record ItemRow(UUID id, UUID orderId, UUID facilityId, UUID patientId, ItemStatus status) {}

    private ItemRow itemRow(UUID itemId) {
        return jdbc.sql("""
                SELECT i.id, i.order_id, o.facility_id, o.patient_id, i.status FROM lab_order_item i JOIN lab_order o ON o.id = i.order_id
                 WHERE i.id = ?""").param(itemId)
            .query((rs, n) -> new ItemRow(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class),
                rs.getObject(4, UUID.class), ItemStatus.valueOf(rs.getString(5)))).optional()
            .orElseThrow(() -> new UserError("lab-item-not-found", "That test order was not found."));
    }

    private Optional<UUID> latestResult(UUID itemId) {
        return jdbc.sql("SELECT id FROM lab_result WHERE order_item_id = ? ORDER BY uploaded_at DESC, id DESC LIMIT 1").param(itemId).query(UUID.class).optional();
    }

    private List<LabOrder> orders(UUID encounterId) {
        record O(UUID id, UUID patient, Urgency urgency, String note, java.time.Instant at, String by) {}
        var os = jdbc.sql("SELECT * FROM lab_order WHERE encounter_id = ? ORDER BY ordered_at, id").param(encounterId)
            .query((rs, n) -> new O(rs.getObject("id", UUID.class), rs.getObject("patient_id", UUID.class), Urgency.valueOf(rs.getString("urgency")),
                rs.getString("note"), rs.getTimestamp("ordered_at").toInstant(), rs.getString("ordered_by_name"))).list();
        List<LabOrder> out = new ArrayList<>();
        for (O o : os) {
            List<UUID> items = jdbc.sql("SELECT id FROM lab_order_item WHERE order_id = ? ORDER BY test_name").param(o.id()).query(UUID.class).list();
            out.add(new LabOrder(o.id(), encounterId, o.patient(), o.urgency(), o.note(), o.at(), o.by(), items.stream().map(this::item).toList()));
        }
        return out;
    }

    private LabItem item(UUID itemId) {
        record I(UUID test, String name, Category cat, ItemStatus status, java.time.Instant cancelledAt, String reason) {}
        I i = jdbc.sql("SELECT * FROM lab_order_item WHERE id = ?").param(itemId)
            .query((rs, n) -> new I(rs.getObject("test_id", UUID.class), rs.getString("test_name"), Category.valueOf(rs.getString("category")),
                ItemStatus.valueOf(rs.getString("status")), rs.getTimestamp("cancelled_at") == null ? null : rs.getTimestamp("cancelled_at").toInstant(),
                rs.getString("cancel_reason"))).single();
        List<LabResult> results = jdbc.sql("""
                SELECT r.id, r.content_type, r.file_name, length(r.file) AS size, r.summary, r.abnormal, r.reported_on, r.uploaded_at, r.uploaded_by_name,
                       r.supersedes, r.correction_reason, v.reviewed_at, v.reviewed_by_name, v.comment
                  FROM lab_result r LEFT JOIN lab_result_review v ON v.result_id = r.id
                 WHERE r.order_item_id = ? ORDER BY r.uploaded_at DESC, r.id DESC""").param(itemId).query((rs, n) -> result(rs)).list();
        return new LabItem(itemId, i.test(), i.name(), i.cat(), i.status(), i.cancelledAt(), i.reason(),
            results.isEmpty() ? null : results.getFirst(), results.isEmpty() ? List.of() : results.subList(1, results.size()));
    }

    private static LabResult result(ResultSet rs) throws SQLException {
        return new LabResult(rs.getObject("id", UUID.class), rs.getString("content_type"), rs.getString("file_name"), rs.getLong("size"),
            rs.getString("summary"), rs.getBoolean("abnormal"), rs.getObject("reported_on", LocalDate.class), rs.getTimestamp("uploaded_at").toInstant(),
            rs.getString("uploaded_by_name"), rs.getObject("supersedes", UUID.class), rs.getString("correction_reason"),
            rs.getTimestamp("reviewed_at") == null ? null : rs.getTimestamp("reviewed_at").toInstant(), rs.getString("reviewed_by_name"), rs.getString("comment"));
    }

    private List<LabWork> work(String where, String order, UUID branch, UUID tenantId, Object... more) {
        record W(UUID item, UUID order, UUID enc, UUID patient, String test, Category cat, Urgency urg, String note, java.time.Instant at, String by,
                 UUID result, Boolean abnormal, String summary, java.time.Instant uploaded) {}
        List<W> rows = jdbc.sql("""
                SELECT i.id, o.id, o.encounter_id, o.patient_id, i.test_name, i.category, o.urgency, o.note, o.ordered_at, o.ordered_by_name,
                       r.id, r.abnormal, r.summary, r.uploaded_at
                  FROM lab_order_item i JOIN lab_order o ON o.id = i.order_id
                  LEFT JOIN LATERAL (SELECT * FROM lab_result x WHERE x.order_item_id = i.id ORDER BY x.uploaded_at DESC, x.id DESC LIMIT 1) r ON true
                 WHERE (?::uuid IS NULL OR o.facility_id = ?) AND """ + " " + where + " ORDER BY " + order + " LIMIT 300")
            .params(java.util.stream.Stream.concat(java.util.stream.Stream.of(branch, branch), Arrays.stream(more)).toList())
            .query((rs, n) -> new W(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class), rs.getObject(4, UUID.class),
                rs.getString(5), Category.valueOf(rs.getString(6)), Urgency.valueOf(rs.getString(7)), rs.getString(8), rs.getTimestamp(9).toInstant(),
                rs.getString(10), rs.getObject(11, UUID.class), (Boolean) rs.getObject(12), rs.getString(13),
                rs.getTimestamp(14) == null ? null : rs.getTimestamp(14).toInstant())).list();
        List<LabWork> out = new ArrayList<>();
        Map<UUID, PatientRegistry.ClinicalFacts> seen = new HashMap<>();
        for (W w : rows) {
            var p = seen.computeIfAbsent(w.patient(), id -> patients.clinicalFacts(tenantId, id).orElse(null));
            if (p == null) continue;
            out.add(new LabWork(w.item(), w.order(), w.enc(), w.patient(), p.fullName(), p.number(), w.test(), w.cat(), w.urg(), w.note(), w.at(), w.by(),
                w.result(), w.abnormal(), w.summary(), w.uploaded(), sampleId(w.item())));
        }
        TenantScope.apply(jdbc, tenantId);
        return out;
    }

    /** The file's real type from its first bytes; null when it is not a PDF, JPEG or PNG. */
    static String contentType(byte[] f) {
        if (f.length >= 5 && f[0] == '%' && f[1] == 'P' && f[2] == 'D' && f[3] == 'F' && f[4] == '-') return "application/pdf";
        if (f.length >= 3 && (f[0] & 0xff) == 0xFF && (f[1] & 0xff) == 0xD8 && (f[2] & 0xff) == 0xFF) return "image/jpeg";
        byte[] png = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
        if (f.length >= 8 && Arrays.equals(Arrays.copyOf(f, 8), png)) return "image/png";
        return null;
    }

    static String cleanName(String name, String type) {
        String n = name == null ? "" : name.replaceAll("[^\\p{L}\\p{N} ._-]", "").strip();
        if (n.length() > 120) n = n.substring(n.length() - 120);
        if (n.isBlank()) n = "report";
        String ext = switch (type) { case "application/pdf" -> ".pdf"; case "image/png" -> ".png"; default -> ".jpg"; };
        return n.toLowerCase(Locale.ROOT).endsWith(ext) || (ext.equals(".jpg") && n.toLowerCase(Locale.ROOT).endsWith(".jpeg")) ? n : n + ext;
    }

    private static String sha256(byte[] b) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b)); }
        catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    private static String blank(String s) { return s == null || s.isBlank() ? null : s.strip(); }

    private static void requireRead(CurrentUser user, UUID facility) {
        if (!Access.can(user, Permission.LAB_ORDER, facility)) Access.require(user, Permission.PATIENT_READ_CLINICAL, facility);
    }
}
