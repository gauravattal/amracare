package in.amracare.selfreg;

import in.amracare.audit.AuditLog;
import in.amracare.identity.CurrentUser;
import in.amracare.notification.NotificationRequest;
import in.amracare.notification.Notifications;
import in.amracare.patient.PatientDtos.NewPatient;
import in.amracare.patient.PatientRegistry;
import in.amracare.patient.PatientTypes.Language;
import in.amracare.patient.PatientTypes.PhoneRelation;
import in.amracare.patient.PatientTypes.Sex;
import in.amracare.shared.IndianMobile;
import in.amracare.shared.Lang;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * DEV-024 (handbook 9ai): a patient registers themselves on the clinic's QR form, with no app and no sign-in. Every
 * step starts from the link's code (policy selfreg_link_by_code), then works inside its hospital.
 * <ol>
 *   <li>{@link #start}: name, mobile, age, sex, language, locality, optionally ABHA number and address, and agreement
 *       to share them for treatment; a 6-digit code goes to the mobile ({@code selfreg.code}, as login codes go). At
 *       most 3 codes per mobile an hour and 30 per link in 10 minutes.</li>
 *   <li>{@link #confirm}: the right code within 10 minutes (5 tries). An existing record with that mobile and the same
 *       name is used; otherwise the patient is registered at the link's branch (SELF_QR). ABHA details fill only what
 *       the record lacks, marked SELF_DECLARED. The patient number is shown and sent ({@code selfreg.done}).</li>
 * </ol>
 */
@Service
public class SelfRegistration {
    static final int TRIES = 5, PER_PHONE_HOUR = 3, PER_LINK_10_MIN = 30;
    static final Duration VALID = Duration.ofMinutes(10);
    private static final SecureRandom RANDOM = new SecureRandom();
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final PatientRegistry patients;
    private final Notifications notifications;
    private final AuditLog audit;
    private final Clock clock;

    SelfRegistration(JdbcClient jdbc, TransactionTemplate tx, PatientRegistry patients, Notifications notifications, AuditLog audit, Clock clock) {
        this.jdbc = jdbc; this.tx = tx; this.patients = patients; this.notifications = notifications; this.audit = audit; this.clock = clock;
    }

    /** The link's hospital and branch, for the page. */
    public record Place(UUID linkId, UUID tenantId, UUID facilityId, String hospital, String branch) {}
    /** What the patient typed, kept to fill the form again after a refusal. */
    public record Form(String fullName, String phone, String age, String sex, String lang, String locality, String abhaNumber,
                       String abhaAddress, boolean agreed) {}
    public record Started(UUID requestId, String phoneEnd, String lang) {}
    public record Done(String number, String fullName, boolean existing, String hospital, String branch, String lang) {}

    private Optional<Place> place(String code) {
        if (code == null || !code.matches("[A-Za-z0-9_-]{16}")) return Optional.empty();
        jdbc.sql("SELECT set_config('app.selfreg_code', ?, true)").param(sha256(code)).query(String.class).single();
        var link = jdbc.sql("SELECT id, tenant_id, facility_id, revoked_at FROM selfreg_link WHERE code_hash = current_setting('app.selfreg_code')")
            .query((rs, n) -> rs.getTimestamp(4) != null ? null : new UUID[]{rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class)})
            .optional();
        jdbc.sql("SELECT set_config('app.selfreg_code', '', true)").query(String.class).single();
        if (link.isEmpty()) return Optional.empty();
        UUID[] l = link.get();
        TenantScope.apply(jdbc, l[1]);
        return jdbc.sql("SELECT t.name, f.name FROM facility f JOIN tenant t ON t.id = f.tenant_id WHERE f.id = ? AND f.active AND t.status = 'ACTIVE'")
            .param(l[2]).query((rs, n) -> new Place(l[0], l[1], l[2], rs.getString(1), rs.getString(2))).optional();
    }

    /** The form's page: the link's place, if the link works (and when it was last opened). */
    public Optional<Place> open(String code) {
        return tx.execute(s -> {
            var p = place(code);
            p.ifPresent(x -> jdbc.sql("UPDATE selfreg_link SET last_seen_at = ? WHERE id = ? AND (last_seen_at IS NULL OR last_seen_at < ?)")
                .params(Timestamp.from(clock.instant()), x.linkId(), Timestamp.from(clock.instant().minusSeconds(60))).update());
            return p;
        });
    }

    public Started start(String code, Form f) {
        String name = f.fullName() == null ? "" : f.fullName().strip().replaceAll("\\s+", " ");
        if (name.length() < 2 || name.length() > 120) throw new UserError("selfreg-name", "Write your full name.");
        String phone = IndianMobile.parse(f.phone()).map(IndianMobile::e164)
            .orElseThrow(() -> new UserError("bad-phone", "Enter a 10-digit mobile number."));
        Integer age = parseInt(f.age());
        if (age == null || age < 0 || age > 120) throw new UserError("selfreg-age", "Write your age in years.");
        if (f.sex() == null || !Set.of("MALE", "FEMALE", "OTHER").contains(f.sex())) throw new UserError("selfreg-sex", "Choose male, female or other.");
        String lang = f.lang() != null && Set.of("en", "mr", "hi").contains(f.lang()) ? f.lang() : "mr";
        String locality = f.locality() == null || f.locality().isBlank() ? null : f.locality().strip();
        if (locality != null && locality.length() > 80) throw new UserError("selfreg-locality", "Write a shorter area name.");
        String abhaNumber = PatientRegistry.abhaNumber(f.abhaNumber()).orElse(null);
        String abhaAddress = PatientRegistry.abhaAddress(f.abhaAddress()).orElse(null);
        if (!f.agreed()) throw new UserError("selfreg-agree", "Tick the box to agree, so the hospital may keep your details for your treatment.");
        String otp = String.format("%06d", RANDOM.nextInt(1_000_000));
        UUID id = UUID.randomUUID();
        Instant now = clock.instant();
        tx.executeWithoutResult(s -> {
            Place p = place(code).orElseThrow(() -> new UserError("selfreg-link-gone", "This form no longer works. Ask at the reception desk."));
            if (jdbc.sql("SELECT count(*) FROM selfreg_request WHERE phone = ? AND created_at > ?").params(phone, Timestamp.from(now.minus(Duration.ofHours(1))))
                    .query(Long.class).single() >= PER_PHONE_HOUR
                || jdbc.sql("SELECT count(*) FROM selfreg_request WHERE link_id = ? AND created_at > ?").params(p.linkId(), Timestamp.from(now.minus(Duration.ofMinutes(10))))
                    .query(Long.class).single() >= PER_LINK_10_MIN)
                throw new UserError("selfreg-limit", "Too many codes just now. Wait a little, or register at the reception desk.");
            jdbc.sql("""
                    INSERT INTO selfreg_request (id, tenant_id, facility_id, link_id, full_name, phone, age_years, sex, lang, locality, abha_number, abha_address,
                      code_hash, created_at, expires_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(id, p.tenantId(), p.facilityId(), p.linkId(), name, phone, age, f.sex(), lang, locality, abhaNumber, abhaAddress, sha256(otp),
                    Timestamp.from(now), Timestamp.from(now.plus(VALID))).update();
            notifications.send(new NotificationRequest(p.tenantId(), null, phone, Lang.of(lang), "selfreg.code", Map.of("code", otp, "hospital", p.hospital()),
                "selfreg-code:" + id));
        });
        return new Started(id, phone.substring(phone.length() - 4), lang);
    }

    private record Pending(UUID id, UUID tenant, UUID facility, String name, String phone, int age, String sex, String lang, String locality,
                           String abhaNumber, String abhaAddress, String codeHash, int attempts, Instant expires, String status) {}

    public Done confirm(String code, UUID requestId, String otp) {
        String wrong = tx.execute(s -> {
            Place p = place(code).orElseThrow(() -> new UserError("selfreg-link-gone", "This form no longer works. Ask at the reception desk."));
            Pending r = pending(p, requestId);
            if (!r.status().equals("PENDING")) return "selfreg-done";
            if (!clock.instant().isBefore(r.expires())) return "selfreg-expired";
            if (r.attempts() >= TRIES) return "selfreg-locked";
            if (otp == null || !MessageDigest.isEqual(r.codeHash().getBytes(StandardCharsets.US_ASCII), sha256(otp.strip()).getBytes(StandardCharsets.US_ASCII))) {
                jdbc.sql("UPDATE selfreg_request SET attempts = attempts + 1, status = CASE WHEN attempts + 1 >= ? THEN 'FAILED' ELSE status END WHERE id = ?")
                    .params(TRIES, r.id()).update();
                return r.attempts() + 1 >= TRIES ? "selfreg-locked" : "selfreg-code-wrong";
            }
            return null;
        });
        if (wrong != null) throw new UserError(wrong, switch (wrong) {
            case "selfreg-done" -> "You are registered already.";
            case "selfreg-expired" -> "The code has expired. Fill in the form again.";
            case "selfreg-locked" -> "Too many wrong codes. Fill in the form again.";
            default -> "That code is not right. Check the message and try again.";
        });
        return tx.execute(s -> {
            Place p = place(code).orElseThrow(() -> new UserError("selfreg-link-gone", "This form no longer works. Ask at the reception desk."));
            Pending r = pending(p, requestId);
            if (!r.status().equals("PENDING")) throw new UserError("selfreg-done", "You are registered already.");
            UUID existing = existing(r);
            UUID patient = existing;
            if (patient == null) {
                var system = new CurrentUser("system:self-registration", p.tenantId(), Set.of(p.facilityId()), Set.of());
                var np = new NewPatient(r.name(), Sex.valueOf(r.sex()), null, r.age(), r.phone(), r.age() < 18 ? PhoneRelation.PARENT : PhoneRelation.SELF,
                    r.locality(), Language.valueOf(r.lang()), List.of(), false, null, true, false, null, null);
                patient = audit.asSystem(p.tenantId(), "self-registration", () -> patients.register(system, p.facilityId(), np)).id();   // audited as the form
            }
            patients.selfDeclared(p.tenantId(), patient, r.abhaNumber(), r.abhaAddress(), existing == null ? "SELF_QR" : null);
            jdbc.sql("UPDATE selfreg_request SET status = 'DONE', patient_id = ?, finished_at = ? WHERE id = ?")
                .params(patient, Timestamp.from(clock.instant()), r.id()).update();
            String number = jdbc.sql("SELECT mrn FROM patient WHERE id = ?").param(patient).query(String.class).single();
            UUID pid = patient;
            audit.recordSystem(p.tenantId(), "self-registration", existing == null ? "patient.self_registered" : "patient.self_registration_matched",
                "patient", pid, Map.of("link", p.linkId().toString(), "abha", r.abhaNumber() != null || r.abhaAddress() != null));
            notifications.send(new NotificationRequest(p.tenantId(), pid, r.phone(), Lang.of(r.lang()), "selfreg.done",
                Map.of("hospital", p.hospital(), "number", number), "selfreg-done:" + r.id()));
            return new Done(number, r.name(), existing != null, p.hospital(), p.branch(), r.lang());
        });
    }

    /** A record with this mobile and the same name (letters and spaces, any case), as web booking finds one (9ad). */
    private UUID existing(Pending r) {
        String wanted = normal(r.name());
        for (var row : jdbc.sql("SELECT id, full_name FROM patient WHERE phone = ? AND merged_into IS NULL AND restricted_at IS NULL ORDER BY created_at")
                .param(r.phone()).query((rs, n) -> new Object[]{rs.getObject(1, UUID.class), rs.getString(2)}).list())
            if (normal((String) row[1]).equals(wanted)) return (UUID) row[0];
        return null;
    }

    private Pending pending(Place p, UUID id) {
        return jdbc.sql("SELECT * FROM selfreg_request WHERE id = ? AND link_id = ? FOR UPDATE").params(id, p.linkId()).query((rs, n) -> new Pending(
                rs.getObject("id", UUID.class), rs.getObject("tenant_id", UUID.class), rs.getObject("facility_id", UUID.class), rs.getString("full_name"),
                rs.getString("phone"), rs.getInt("age_years"), rs.getString("sex"), rs.getString("lang"), rs.getString("locality"),
                rs.getString("abha_number"), rs.getString("abha_address"), rs.getString("code_hash"), rs.getInt("attempts"),
                rs.getTimestamp("expires_at").toInstant(), rs.getString("status")))
            .optional().orElseThrow(() -> new UserError("selfreg-expired", "The code has expired. Fill in the form again."));
    }

    static String normal(String name) { return name == null ? "" : name.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{M}]+", " ").strip(); }
    private static Integer parseInt(String s) { try { return s == null ? null : Integer.valueOf(s.strip()); } catch (NumberFormatException e) { return null; } }

    static String sha256(String s) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
