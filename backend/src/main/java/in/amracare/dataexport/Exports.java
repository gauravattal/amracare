package in.amracare.dataexport;

import in.amracare.audit.AuditLog;
import in.amracare.dataexport.ExportDtos.*;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.identity.StaffNames;
import in.amracare.notification.NotificationRequest;
import in.amracare.notification.Notifications;
import in.amracare.shared.IndianMobile;
import in.amracare.shared.IstClock;
import in.amracare.shared.Lang;
import in.amracare.shared.Refused;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Period;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * DEV-049, EC-69 (handbook 9af): "Bulk export of patient data → owner role only, reason required, watermark, alert to
 * owner".
 * <ul>
 *   <li>Only owners (DATA_EXPORT). An owner first sets the alert mobile; changing it alerts the old and new numbers.</li>
 *   <li>Each export needs a reason (10–300 characters) and is limited to 3 per hospital in 24 hours.</li>
 *   <li>The alert ({@code security.bulk_export}, a required message: WhatsApp then SMS, also after STOP) is queued in
 *       the same transaction as the export, so no file can be had without it.</li>
 *   <li>The file is made when downloaded: once, within 15 minutes, by the owner who asked. It is watermarked: three
 *       "#" lines naming the hospital, the person, the time, the reason and the export's reference, and every row's
 *       last column is that reference with the row number. Its SHA-256 and row count are recorded.</li>
 *   <li>Merged and restricted (DPDP) patients are left out; clinical data, ABHA and health-card numbers never go out.</li>
 * </ul>
 */
@Service
public class Exports {
    static final int PER_DAY = 3;
    static final Duration VALID = Duration.ofMinutes(15);
    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("HH:mm, dd-MM-yyyy");
    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final Notifications notifications;
    private final Clock clock;

    Exports(JdbcClient jdbc, AuditLog audit, Notifications notifications, Clock clock) {
        this.jdbc = jdbc; this.audit = audit; this.notifications = notifications; this.clock = clock;
    }

    /** A finished file to send: its name, its bytes and its reference. */
    public record ExportFile(String fileName, byte[] bytes, String ref) {}

    // ---------------------------------------------------------------- where alerts go

    @Transactional
    public ExportSettings settings(CurrentUser user, UUID branch) {
        Access.require(user, Permission.DATA_EXPORT, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return jdbc.sql("SELECT alert_name, alert_phone, alert_lang, updated_at, updated_name FROM export_setting").query((rs, n) ->
                new ExportSettings(true, rs.getString(1), rs.getString(2), ExportLang.valueOf(rs.getString(3)), rs.getTimestamp(4).toInstant(), rs.getString(5)))
            .optional().orElse(new ExportSettings(false, null, null, null, null, null));
    }

    @Transactional
    public ExportSettings saveSettings(CurrentUser user, UUID branch, SaveExportSettings in) {
        Access.require(user, Permission.DATA_EXPORT, branch);
        String phone = IndianMobile.parse(in.alertPhone()).map(IndianMobile::e164)
            .orElseThrow(() -> new UserError("bad-phone", "Enter a 10-digit Indian mobile number."));
        TenantScope.apply(jdbc, user.tenantId());
        String old = jdbc.sql("SELECT alert_phone FROM export_setting FOR UPDATE").query(String.class).optional().orElse(null);
        Timestamp now = Timestamp.from(clock.instant());
        String name = StaffNames.of(user);
        jdbc.sql("""
                INSERT INTO export_setting (tenant_id, alert_name, alert_phone, alert_lang, updated_at, updated_by, updated_name)
                VALUES (current_tenant(), ?, ?, ?, ?, ?, ?)
                ON CONFLICT (tenant_id) DO UPDATE SET alert_name = excluded.alert_name, alert_phone = excluded.alert_phone,
                  alert_lang = excluded.alert_lang, updated_at = excluded.updated_at, updated_by = excluded.updated_by, updated_name = excluded.updated_name""")
            .params(in.alertName().strip(), phone, in.alertLang().name(), now, user.userId(), name).update();
        audit.record("data_export.alert_set", "export_setting", null, branch,
            Map.of("phoneEnd", phone.substring(phone.length() - 4), "changed", old != null && !old.equals(phone)));
        if (old != null && !old.equals(phone)) {
            // tell both numbers: a stolen owner login cannot quietly move the alerts away
            Lang lang = Lang.of(in.alertLang().name());
            Map<String, String> params = Map.of("hospital", hospital(), "who", name, "phoneEnd", phone.substring(phone.length() - 4));
            for (String to : List.of(old, phone))
                notifications.send(new NotificationRequest(user.tenantId(), null, to, lang, "security.export_alert_changed", params, null));
        }
        return settings(user, branch);
    }

    // ---------------------------------------------------------------- exports

    @Transactional
    public List<DataExport> list(CurrentUser user, UUID branch) {
        Access.require(user, Permission.DATA_EXPORT, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return jdbc.sql("""
                SELECT e.*, f.name AS branch_name FROM data_export e LEFT JOIN facility f ON f.id = e.facility_id
                ORDER BY e.created_at DESC LIMIT 50""").query((rs, n) -> row(rs, user)).list();
    }

    @Transactional
    public DataExport create(CurrentUser user, UUID branch, NewExport in) {
        Access.require(user, Permission.DATA_EXPORT, branch);
        String reason = in.reason().strip().replaceAll("\\s+", " ");
        if (reason.length() < 10) throw new UserError("export-reason", "Write why the data is needed, in at least 10 letters.");
        if (in.branchId() != null && !user.facilityIds().contains(in.branchId()))
            throw new Refused("export-branch", "You do not work at that branch.");
        TenantScope.apply(jdbc, user.tenantId());
        var alert = jdbc.sql("SELECT alert_phone, alert_lang FROM export_setting FOR UPDATE")   // also queues exports one by one
            .query((rs, n) -> new String[]{rs.getString(1), rs.getString(2)}).optional()
            .orElseThrow(() -> new UserError("export-alert-missing", "Set the mobile for export alerts first."));
        Instant now = clock.instant();
        long recent = jdbc.sql("SELECT count(*) FROM data_export WHERE created_at > ? AND created_at <= ?")
            .params(Timestamp.from(now.minus(Duration.ofHours(24))), Timestamp.from(now))
            .query(Long.class).single();
        if (recent >= PER_DAY) throw new UserError("export-limit", "At most 3 exports in 24 hours. Try again tomorrow.");
        String branchName = in.branchId() == null ? null
            : jdbc.sql("SELECT name FROM facility WHERE id = ?").param(in.branchId()).query(String.class).optional()
                .orElseThrow(() -> new Refused("export-branch", "You do not work at that branch."));

        UUID id = UUID.randomUUID();
        String ref = newRef();
        String name = StaffNames.of(user);
        jdbc.sql("""
                INSERT INTO data_export (id, tenant_id, ref, kind, with_contact, facility_id, reason, created_at, created_by, created_name, expires_at, alert_phone)
                VALUES (?, current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
            .params(id, ref, in.kind().name(), in.withContact(), in.branchId(), reason, Timestamp.from(now), user.userId(), name,
                Timestamp.from(now.plus(VALID)), alert[0]).update();
        audit.record("data_export.requested", "data_export", id, branch, Map.of("ref", ref, "kind", in.kind().name(),
            "withContact", in.withContact(), "branch", in.branchId() == null ? "all" : in.branchId().toString(), "reason", reason));
        Lang lang = Lang.of(alert[1]);
        notifications.send(new NotificationRequest(user.tenantId(), null, alert[0], lang, "security.bulk_export", Map.of(
            "hospital", hospital(), "who", name, "what", what(lang, branchName, in.withContact()),
            "when", new IstClock(clock).now().format(WHEN), "ref", ref), "bulk-export:" + id));
        return get(user, id);
    }

    /** The file: once, within 15 minutes, by the owner who asked; watermarked; its hash and row count recorded. */
    @Transactional
    public ExportFile download(CurrentUser user, UUID branch, UUID id) {
        Access.require(user, Permission.DATA_EXPORT, branch);
        TenantScope.apply(jdbc, user.tenantId());
        var e = jdbc.sql("SELECT * FROM data_export WHERE id = ? FOR UPDATE").param(id).query((rs, n) -> new Object[]{
                rs.getString("created_by"), rs.getTimestamp("downloaded_at"), rs.getTimestamp("expires_at").toInstant(), rs.getString("ref"),
                rs.getBoolean("with_contact"), rs.getObject("facility_id", UUID.class), rs.getString("reason"), rs.getString("created_name"),
                rs.getTimestamp("created_at").toInstant()})
            .optional().orElseThrow(() -> new UserError("export-not-found", "No such export."));
        if (!user.userId().equals(e[0])) throw new Refused("export-not-yours", "Only the owner who asked for this export can download it.");
        if (e[1] != null) throw new Refused("export-downloaded", "This export was downloaded already. Ask for a new one.");
        if (!clock.instant().isBefore((Instant) e[2])) throw new Refused("export-expired", "This export has expired. Ask for a new one.");
        String ref = (String) e[3];
        var csv = csv(ref, (boolean) e[4], (UUID) e[5], (String) e[6], (String) e[7], (Instant) e[8]);
        String sha = sha256(csv.bytes());
        jdbc.sql("UPDATE data_export SET downloaded_at = ?, row_count = ?, file_sha256 = ? WHERE id = ?")
            .params(Timestamp.from(clock.instant()), csv.rows(), sha, id).update();
        audit.record("data_export.downloaded", "data_export", id, branch, Map.of("ref", ref, "rows", csv.rows(), "sha256", sha));
        return new ExportFile("amracare-patients-" + ref + ".csv", csv.bytes(), ref);
    }

    // ---------------------------------------------------------------- the file

    private record Csv(byte[] bytes, int rows) {}

    static final List<String> COLUMNS = List.of("patient_number", "full_name", "sex", "birth_date", "birth_date_estimated", "age_years",
        "preferred_language", "registered_on", "registered_branch");
    static final List<String> CONTACT = List.of("mobile", "mobile_belongs_to", "locality");

    private Csv csv(String ref, boolean withContact, UUID facility, String reason, String by, Instant at) {
        StringBuilder out = new StringBuilder("\uFEFF");                // BOM: spreadsheets then read Marathi and Hindi correctly
        String when = at.atZone(IstClock.IST).format(DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm")) + " IST";
        out.append("# CONFIDENTIAL patient data of ").append(oneLine(hospital())).append(". Do not share, forward or upload it.\r\n");
        out.append("# Exported by ").append(oneLine(by)).append(" on ").append(when).append(". Reason: ").append(oneLine(reason)).append("\r\n");
        out.append("# Export ").append(ref).append(": the last column of every row carries this reference.\r\n");
        List<String> header = new ArrayList<>(COLUMNS);
        if (withContact) header.addAll(CONTACT);
        header.add("export_ref");
        line(out, header);
        LocalDate today = new IstClock(clock).today();
        int[] n = {0};
        jdbc.sql("""
                SELECT p.mrn, p.full_name, p.sex, p.birth_date, p.birth_date_estimated, p.preferred_language, p.created_at, f.name,
                       p.phone, p.phone_relation, p.locality
                FROM patient p LEFT JOIN facility f ON f.id = p.registered_facility_id
                WHERE p.merged_into IS NULL AND p.restricted_at IS NULL AND (CAST(? AS uuid) IS NULL OR p.registered_facility_id = ?)
                ORDER BY p.created_at, p.mrn""")
            .params(facility, facility)
            .query(rs -> {
                n[0]++;
                LocalDate birth = rs.getObject(4, LocalDate.class);
                List<String> cells = new ArrayList<>(List.of(s(rs.getString(1)), s(rs.getString(2)), s(rs.getString(3)),
                    birth == null ? "" : birth.toString(), rs.getBoolean(5) ? "yes" : "no",
                    birth == null ? "" : String.valueOf(Period.between(birth, today).getYears()), s(rs.getString(6)),
                    rs.getTimestamp(7).toInstant().atZone(IstClock.IST).toLocalDate().toString(), s(rs.getString(8))));
                if (withContact) cells.addAll(List.of(s(rs.getString(9)), s(rs.getString(10)), s(rs.getString(11))));
                cells.add(ref + "-" + n[0]);
                line(out, cells);
            });
        return new Csv(out.toString().getBytes(StandardCharsets.UTF_8), n[0]);
    }

    private static String s(String v) { return v == null ? "" : v; }
    private static String oneLine(String v) { return v.replaceAll("[\\r\\n]+", " "); }

    /** RFC 4180, every cell quoted; a cell a spreadsheet would run as a formula starts with ' (OWASP CSV injection). */
    static void line(StringBuilder out, List<String> cells) {
        for (int i = 0; i < cells.size(); i++) {
            if (i > 0) out.append(',');
            out.append('"').append(cell(cells.get(i)).replace("\"", "\"\"")).append('"');
        }
        out.append("\r\n");
    }
    static String cell(String v) {
        return !v.isEmpty() && "=+-@\t\r".indexOf(v.charAt(0)) >= 0 ? "'" + v : v;
    }

    // ---------------------------------------------------------------- helpers

    private DataExport get(CurrentUser user, UUID id) {
        return jdbc.sql("SELECT e.*, f.name AS branch_name FROM data_export e LEFT JOIN facility f ON f.id = e.facility_id WHERE e.id = ?")
            .param(id).query((rs, n) -> row(rs, user)).single();
    }

    private DataExport row(ResultSet rs, CurrentUser user) throws SQLException {
        var downloaded = rs.getTimestamp("downloaded_at");
        Instant expires = rs.getTimestamp("expires_at").toInstant();
        ExportState state = downloaded != null ? ExportState.DOWNLOADED : clock.instant().isBefore(expires) ? ExportState.READY : ExportState.EXPIRED;
        String phone = rs.getString("alert_phone");
        Integer rows = rs.getObject("row_count", Integer.class);
        return new DataExport(rs.getObject("id", UUID.class), rs.getString("ref"), ExportKind.valueOf(rs.getString("kind")), rs.getBoolean("with_contact"),
            rs.getObject("facility_id", UUID.class), rs.getString("branch_name"), rs.getString("reason"), rs.getTimestamp("created_at").toInstant(),
            rs.getString("created_name"), expires, phone.substring(phone.length() - 4), downloaded == null ? null : downloaded.toInstant(),
            rows, rs.getString("file_sha256"), state, user.userId().equals(rs.getString("created_by")));
    }

    private String hospital() { return jdbc.sql("SELECT name FROM tenant WHERE id = current_tenant()").query(String.class).optional().orElse(""); }

    static String what(Lang lang, String branch, boolean contact) {
        String where = branch != null ? branch : switch (lang) { case EN -> "all branches"; case MR -> "सर्व शाखा"; case HI -> "सभी शाखाएँ"; };
        if (!contact) return where;
        return where + switch (lang) { case EN -> ", with mobile numbers"; case MR -> ", मोबाइल नंबरसह"; case HI -> ", मोबाइल नंबर सहित"; };
    }

    static String newRef() {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 8; i++) b.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        return b.toString();
    }

    static String sha256(byte[] b) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b)); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
