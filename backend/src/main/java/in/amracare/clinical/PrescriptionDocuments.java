package in.amracare.clinical;

import in.amracare.audit.AuditLog;
import in.amracare.clinical.PrescriptionChecks.Severity;
import in.amracare.clinical.PrescriptionDtos.*;
import in.amracare.documents.Documents;
import in.amracare.documents.RenderedDocument;
import in.amracare.documents.RxSheet;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.notification.NotificationRequest;
import in.amracare.notification.Notifications;
import in.amracare.opd.Schedules;
import in.amracare.opd.TokenQueue;
import in.amracare.patient.PatientRegistry;
import in.amracare.shared.Ids;
import in.amracare.shared.IstClock;
import in.amracare.shared.Lang;
import in.amracare.shared.UserError;
import in.amracare.tenancy.Facilities;
import in.amracare.tenancy.TenantScope;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * DEV-032 the prescription as a PDF in the patient's language (handbook 9o). After a signature
 * ({@link PrescriptionSigned}) the PDF of that version is made in the patient's language, stored, and sent to the
 * patient as a secret link valid for 30 days ({@code rx.ready}, or {@code rx.updated} for a changed prescription),
 * in the app first and otherwise as the hospital chose (9c). Staff print any signed version in any language and send
 * the link again. PDFs and links are never changed or deleted; a link's code is stored only as its SHA-256.
 * Rendering (Gotenberg) runs outside database transactions.
 */
@Service
public class PrescriptionDocuments {
    static final Duration LINK_LIFE = Duration.ofDays(30);
    private static final SecureRandom RANDOM = new SecureRandom();
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final Prescriptions prescriptions;
    private final Encounters encounters;
    private final Vitals vitals;
    private final PatientRegistry patients;
    private final Facilities facilities;
    private final Schedules schedules;
    private final TokenQueue queue;
    private final Documents documents;
    private final Notifications notifications;
    private final AuditLog audit;
    private final Clock clock;
    private final String publicUrl;

    PrescriptionDocuments(JdbcClient jdbc, PlatformTransactionManager txm, Prescriptions prescriptions, Encounters encounters, Vitals vitals,
                          PatientRegistry patients, Facilities facilities, Schedules schedules, TokenQueue queue, Documents documents,
                          Notifications notifications, AuditLog audit, Clock clock,
                          @Value("${amracare.links.public-url:http://localhost:5173}") String publicUrl) {
        this.jdbc = jdbc; this.tx = new TransactionTemplate(txm); this.prescriptions = prescriptions; this.encounters = encounters;
        this.vitals = vitals; this.patients = patients; this.facilities = facilities; this.schedules = schedules; this.queue = queue;
        this.documents = documents; this.notifications = notifications; this.audit = audit; this.clock = clock;
        this.publicUrl = publicUrl.replaceAll("/+$", "");
    }

    /** After the signing transaction commits, on another thread: the PDF, and the link to the patient (once). */
    @Async
    @TransactionalEventListener
    void onSigned(PrescriptionSigned e) {
        Built b = tx.execute(s -> build(e.tenantId(), e.prescriptionId(), e.version(), null));
        UUID doc = ensureDocument(e.tenantId(), b, "system");
        if (b.phone() == null) return;
        tx.executeWithoutResult(s -> {
            TenantScope.apply(jdbc, e.tenantId());
            boolean sent = jdbc.sql("SELECT count(*) FROM prescription_link WHERE document_id = ? AND created_by = 'system'")
                .param(doc).query(Integer.class).single() > 0;
            if (!sent) link(e.tenantId(), b, doc, "system", "rx:" + e.prescriptionId() + ":v" + e.version());
        });
    }

    public record PdfFile(byte[] pdf, String filename) {}

    /** A signed version (default the one in force) in a language (default the patient's), for printing. */
    public PdfFile pdf(CurrentUser user, UUID encounterId, Lang lang, Integer version) {
        Built b = tx.execute(s -> {
            UUID rx = rxFor(user, encounterId, false);
            return build(user.tenantId(), rx, version == null ? inForce(rx) : version, lang);
        });
        UUID doc = ensureDocument(user.tenantId(), b, user.userId());
        return tx.execute(s -> {
            TenantScope.apply(jdbc, user.tenantId());
            byte[] pdf = jdbc.sql("SELECT pdf FROM prescription_document WHERE id = ?").param(doc).query(byte[].class).single();
            audit.record("prescription.printed", "prescription", b.rxId(), b.facilityId(),
                Map.of("version", b.version(), "language", b.lang().code()));
            return new PdfFile(pdf, "prescription-" + b.sheet().rxNo() + ".pdf");
        });
    }

    /** Sends the patient a new link to the prescription in force, in their language. */
    public RxShare send(CurrentUser user, UUID encounterId) {
        Built b = tx.execute(s -> {
            UUID rx = rxFor(user, encounterId, true);
            return build(user.tenantId(), rx, inForce(rx), null);
        });
        if (b.phone() == null) throw new UserError("no-phone", "This patient has no mobile number to send the prescription to.");
        UUID doc = ensureDocument(user.tenantId(), b, user.userId());
        return tx.execute(s -> {
            link(user.tenantId(), b, doc, user.userId(), null);
            audit.record("prescription.sent", "prescription", b.rxId(), b.facilityId(), Map.of("version", b.version(), "language", b.lang().code()));
            return shares(user.tenantId(), b.rxId()).getFirst();
        });
    }

    /** The links sent for a visit's prescription, newest first. */
    public List<RxShare> shares(CurrentUser user, UUID encounterId) {
        return tx.execute(s -> {
            UUID rx = rxFor(user, encounterId, false);
            return shares(user.tenantId(), rx);
        });
    }

    /** The public link: the PDF, or nothing when the code is unknown or the link has expired. */
    public Optional<PdfFile> open(String code) {
        if (code == null || !code.matches("[A-Za-z0-9_-]{43}")) return Optional.empty();
        String hash = sha256(code);
        return tx.execute(s -> {
            jdbc.sql("SELECT set_config('app.rx_code', ?, true)").param(hash).query(String.class).single();
            record Hit(UUID link, UUID tenant, UUID rx, Instant expires, byte[] pdf, String lang) {}
            var hit = jdbc.sql("""
                    SELECT l.id, l.tenant_id, d.prescription_id, l.expires_at, d.pdf, d.language
                      FROM prescription_link l JOIN prescription_document d ON d.id = l.document_id WHERE l.code_hash = ?""")
                .param(hash).query((rs, n) -> new Hit(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class),
                    rs.getTimestamp(4).toInstant(), rs.getBytes(5), rs.getString(6))).optional();
            jdbc.sql("SELECT set_config('app.rx_code', '', true)").query(String.class).single();
            if (hit.isEmpty() || !hit.get().expires().isAfter(clock.instant())) return Optional.<PdfFile>empty();
            TenantScope.apply(jdbc, hit.get().tenant());
            audit.recordSystem(hit.get().tenant(), "rx-link", "prescription.link_opened", "prescription", hit.get().rx(),
                Map.of("link", hit.get().link().toString()));
            return Optional.of(new PdfFile(hit.get().pdf(), "prescription.pdf"));
        });
    }

    // ---------------------------------------------------------------- building

    record Built(UUID rxId, UUID facilityId, UUID patientId, int version, Lang lang, RxSheet sheet, String phone, String hospital,
                 String doctor, boolean revision) {}

    private UUID rxFor(CurrentUser user, UUID encounterId, boolean write) {
        TenantScope.apply(jdbc, user.tenantId());
        var e = encounters.head(encounterId);
        if (write) Access.require(user, Permission.PRESCRIPTION_WRITE, e.facilityId());
        else if (!Access.can(user, Permission.PRESCRIPTION_WRITE, e.facilityId()) && !Access.can(user, Permission.DISPENSE, e.facilityId()))
            Access.require(user, Permission.PATIENT_READ_CLINICAL, e.facilityId());
        return prescriptions.rxId(encounterId).orElseThrow(() -> new UserError("prescription-not-found", "This visit has no prescription."));
    }

    private int inForce(UUID rxId) {
        return prescriptions.versions(rxId).stream().filter(v -> v.status() == RxStatus.SIGNED).findFirst()
            .orElseThrow(() -> new UserError("prescription-not-signed", "The prescription is not signed yet.")).version();
    }

    private Built build(UUID tenant, UUID rxId, int version, Lang langWanted) {
        TenantScope.apply(jdbc, tenant);
        UUID encounterId = jdbc.sql("SELECT encounter_id FROM prescription WHERE id = ?").param(rxId).query(UUID.class).single();
        List<RxVersion> all = prescriptions.versions(rxId);
        RxVersion v = all.stream().filter(x -> x.version() == version && x.status() == RxStatus.SIGNED).findFirst()
            .orElseThrow(() -> new UserError("prescription-not-signed", "That version of the prescription is not signed."));
        int signedNo = (int) all.stream().filter(x -> x.status() == RxStatus.SIGNED && x.version() <= version).count();
        var head = encounters.head(encounterId);
        var note = encounters.signedNote(encounterId).orElse(null);
        var facts = patients.clinicalFacts(tenant, head.patientId()).orElseThrow();
        var contact = patients.contact(tenant, head.patientId()).orElseThrow();
        var header = facilities.header(tenant, head.facilityId()).orElseThrow();
        Integer token = null;
        String doctorName = head.doctorName(), qualification = null, regNo = null;
        if (head.sessionKey() != null) {
            var lineup = queue.lineup(tenant, head.sessionKey()).orElse(null);
            if (lineup != null) {
                var card = schedules.doctorCard(tenant, lineup.session().doctorId()).orElse(null);
                if (card != null) { doctorName = card.fullName(); qualification = card.qualification(); regNo = card.registrationNumber(); }
            }
        }
        if (head.tokenId() != null) token = queue.token(tenant, head.tokenId()).map(TokenQueue.LineupToken::number).orElse(null);
        var reading = vitals.latestForVisit(tenant, head.tokenId(), head.patientId(), head.careStartedAt().minus(Duration.ofHours(6))).orElse(null);
        TenantScope.apply(jdbc, tenant);

        LocalDateTime signedAt = LocalDateTime.ofInstant(v.writtenAt(), IstClock.IST);
        String rxNo = "RX-" + signedAt.format(DateTimeFormatter.ofPattern("yyMMdd")) + "-"
            + rxId.toString().replace("-", "").substring(26).toUpperCase(Locale.ROOT);
        var items = v.items().stream().map(i -> new RxSheet.Item(medicine(i), i.strength(), i.form(), i.dose().toPlainString(), i.doseUnit().name(),
            i.frequency().name(), i.durationDays(), i.timing().name(), i.instructions(),
            i.overrideReason() == null ? List.of() : i.issues().stream().filter(x -> x.severity() == Severity.STOP).map(x -> x.code().name()).toList(),
            i.overrideReason())).toList();
        RxSheet.Vitals vit = reading == null ? (v.weightKg() == null ? null : new RxSheet.Vitals(null, null, null, v.weightKg(), null, null))
            : new RxSheet.Vitals(reading.systolic(), reading.diastolic(), reading.pulse(),
                reading.weightKg() != null ? reading.weightKg() : v.weightKg(), reading.temperatureC(), reading.spo2());
        Integer months = Vitals.ageMonths(facts.birthDate(), signedAt.toLocalDate());
        String sex = switch (facts.sex()) { case "MALE" -> "M"; case "FEMALE" -> "F"; default -> "O"; };
        var sheet = new RxSheet(rxNo, signedNo, signedNo > 1 ? v.reason() : null,
            LocalDateTime.ofInstant(head.careStartedAt(), IstClock.IST), signedAt, token,
            new RxSheet.Hospital(header.hospital(), header.branch(), header.city()),
            new RxSheet.Doctor(doctorName, qualification, regNo, v.writtenByName()),
            new RxSheet.Patient(facts.fullName(), months, facts.birthDateEstimated(), sex, facts.number()), vit,
            note == null ? null : note.chiefComplaint(), note == null ? null : note.diagnosis(), note == null ? null : note.plan(),
            note == null ? null : note.followUp(), facts.allergies(), items);
        Lang lang = langWanted != null ? langWanted : Lang.of(contact.language().name());
        boolean canMessage = contact.phone() != null && !contact.unknown() && contact.mergedInto() == null;
        return new Built(rxId, head.facilityId(), head.patientId(), version, lang, sheet, canMessage ? contact.phone() : null,
            header.hospital(), doctorName, signedNo > 1);
    }

    /** The stored PDF of this version and language, made now if missing (rendering outside any transaction). */
    private UUID ensureDocument(UUID tenant, Built b, String by) {
        Optional<UUID> existing = tx.execute(s -> findDocument(tenant, b));
        if (existing.isPresent()) return existing.get();
        RenderedDocument r = documents.prescription(b.sheet(), b.lang());
        return tx.execute(s -> {
            TenantScope.apply(jdbc, tenant);
            jdbc.sql("""
                INSERT INTO prescription_document (id, tenant_id, prescription_id, version, language, template, template_version, sha256, pdf,
                                                   created_at, created_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT (prescription_id, version, language) DO NOTHING""")
                .params(Ids.newId(), tenant, b.rxId(), b.version(), b.lang().code(), r.template(), r.version(), r.sha256(), r.pdf(),
                    Timestamp.from(clock.instant()), by).update();
            return findDocument(tenant, b).orElseThrow();
        });
    }

    private Optional<UUID> findDocument(UUID tenant, Built b) {
        TenantScope.apply(jdbc, tenant);
        return jdbc.sql("SELECT id FROM prescription_document WHERE prescription_id = ? AND version = ? AND language = ?")
            .params(b.rxId(), b.version(), b.lang().code()).query(UUID.class).optional();
    }

    /** A new secret link and the message carrying it; inside a transaction. */
    private UUID link(UUID tenant, Built b, UUID doc, String by, String dedup) {
        String code = newCode();
        UUID id = Ids.newId();
        Instant now = clock.instant();
        var msg = notifications.send(new NotificationRequest(tenant, b.patientId(), b.phone(), b.lang(), b.revision() ? "rx.updated" : "rx.ready",
            Map.of("hospital", b.hospital(), "doctor", b.doctor(), "link", publicUrl + "/api/rx/" + code), dedup == null ? "rx:link:" + id : dedup));
        TenantScope.apply(jdbc, tenant);
        jdbc.sql("""
            INSERT INTO prescription_link (id, tenant_id, document_id, code_hash, expires_at, message_id, created_at, created_by)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)""")
            .params(id, tenant, doc, sha256(code), Timestamp.from(now.plus(LINK_LIFE)), msg.id(), Timestamp.from(now), by).update();
        return id;
    }

    private List<RxShare> shares(UUID tenant, UUID rxId) {
        TenantScope.apply(jdbc, tenant);
        record Row(int version, String lang, Instant at, String by, Instant expires, UUID message) {}
        var rows = jdbc.sql("""
                SELECT d.version, d.language, l.created_at, l.created_by, l.expires_at, l.message_id
                  FROM prescription_link l JOIN prescription_document d ON d.id = l.document_id
                 WHERE d.prescription_id = ? ORDER BY l.created_at DESC, l.id DESC""").param(rxId)
            .query((rs, n) -> new Row(rs.getInt(1), rs.getString(2), rs.getTimestamp(3).toInstant(), rs.getString(4),
                rs.getTimestamp(5).toInstant(), rs.getObject(6, UUID.class))).list();
        List<RxShare> out = new ArrayList<>();
        for (Row r : rows) {
            String status = r.message() == null ? null : notifications.status(tenant, r.message()).orElse(null);
            TenantScope.apply(jdbc, tenant);
            out.add(new RxShare(r.version(), r.lang(), r.at(), r.by(), r.expires(), status));
        }
        return out;
    }

    /** "Amoxicillin (Mox) 500 mg capsule" → "Amoxicillin (Mox)": strength and form print in their own place. */
    static String medicine(RxItem i) {
        String tail = " " + i.strength() + " " + i.form().toLowerCase(Locale.ROOT);
        return i.drugName().endsWith(tail) ? i.drugName().substring(0, i.drugName().length() - tail.length()) : i.drugName();
    }

    static String newCode() {
        byte[] b = new byte[32];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    static String sha256(String s) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(java.nio.charset.StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
