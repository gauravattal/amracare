package in.amracare.analyser;

import in.amracare.analyser.AnalyserDtos.*;
import in.amracare.audit.AuditLog;
import in.amracare.clinical.LabOrders;
import in.amracare.documents.Documents;
import in.amracare.documents.LabReportSheet;
import in.amracare.identity.*;
import in.amracare.shared.Ids;
import in.amracare.shared.IstClock;
import in.amracare.shared.Lang;
import in.amracare.shared.UserError;
import in.amracare.tenancy.Facilities;
import in.amracare.tenancy.TenantScope;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.Period;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * DEV-096 (handbook 9bl): analysers registered per branch (LAB_MANAGE) with a key shown once and kept only as its
 * SHA-256; the lab bridge posts each message with that key. Every message is kept as sent; each specimen whose sample
 * id is an open test at the analyser's branch becomes that test's result (a PDF of the values; abnormal when any value
 * is flagged), and the doctor reviews it as any other result. The rest wait on the lab desk to be attached by hand.
 */
@Service
public class Analysers {
    static final JsonMapper JSON = JsonMapper.builder().build();
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.ENGLISH);
    private final JdbcClient jdbc;
    private final LabOrders lab;
    private final Documents documents;
    private final Facilities facilities;
    private final AuditLog audit;
    private final Clock clock;

    Analysers(JdbcClient jdbc, LabOrders lab, Documents documents, Facilities facilities, AuditLog audit, Clock clock) {
        this.jdbc = jdbc; this.lab = lab; this.documents = documents; this.facilities = facilities; this.audit = audit; this.clock = clock;
    }

    // ---------------------------------------------------------------- set-up

    @Transactional
    public WithKey add(CurrentUser user, UUID branch, NewAnalyser in) {
        Access.require(user, Permission.LAB_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        UUID id = Ids.newId();
        byte[] raw = new byte[24];
        RANDOM.nextBytes(raw);
        String key = "an_" + Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        jdbc.sql("INSERT INTO lab_analyser (id, tenant_id, facility_id, name, model, protocol, created_at, created_by, created_name) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)")
            .params(id, user.tenantId(), branch, in.name().strip(), in.model().strip(), in.protocol().name(), Timestamp.from(clock.instant()), user.userId(),
                StaffNames.of(user)).update();
        jdbc.sql("INSERT INTO lab_analyser_key (key_hash, tenant_id, analyser_id) VALUES (?, ?, ?)").params(sha256(key), user.tenantId(), id).update();
        audit.record("lab.analyser_added", "lab_analyser", id, branch, Map.of("model", in.model().strip(), "protocol", in.protocol().name()));
        return new WithKey(view(id), key);
    }

    @Transactional
    public Analyser setActive(CurrentUser user, UUID branch, UUID id, boolean active) {
        Access.require(user, Permission.LAB_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        if (jdbc.sql("UPDATE lab_analyser SET active = ? WHERE id = ? AND facility_id = ?").params(active, id, branch).update() == 0)
            throw new UserError("analyser-not-found", "That analyser is not at this branch.");
        audit.record(active ? "lab.analyser_on" : "lab.analyser_off", "lab_analyser", id, branch, Map.of());
        return view(id);
    }

    @Transactional(readOnly = true)
    public List<Analyser> list(CurrentUser user, UUID branch) {
        if (!Access.can(user, Permission.LAB_MANAGE, branch)) Access.require(user, Permission.LAB_RESULT_UPLOAD, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return jdbc.sql("SELECT id FROM lab_analyser WHERE facility_id = ? ORDER BY name").param(branch).query(UUID.class).list().stream().map(this::view).toList();
    }

    // ---------------------------------------------------------------- messages from the lab bridge

    public record Answer(Ingest ingest, String ack) {}

    /** The bridge posts one message with the analyser's key. Refused (null) for an unknown or switched-off key. */
    @Transactional
    public Optional<Answer> ingest(String key, String raw) {
        if (key == null || key.length() < 10) return Optional.empty();
        record K(UUID tenant, UUID analyser) {}
        var k = jdbc.sql("SELECT tenant_id, analyser_id FROM lab_analyser_key WHERE key_hash = ?").param(sha256(key))
            .query((rs, n) -> new K(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class))).optional();
        if (k.isEmpty()) return Optional.empty();
        TenantScope.apply(jdbc, k.get().tenant());
        record A(UUID branch, String name, String model, String protocol, boolean active) {}
        var a = jdbc.sql("SELECT facility_id, name, model, protocol, active FROM lab_analyser WHERE id = ?").param(k.get().analyser())
            .query((rs, n) -> new A(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4), rs.getBoolean(5))).single();
        if (!a.active()) return Optional.empty();
        UUID messageId = Ids.newId();
        AnalyserMessages.Parsed parsed;
        String error = null;
        try { parsed = AnalyserMessages.parse(a.protocol(), raw); }
        catch (RuntimeException e) { parsed = new AnalyserMessages.Parsed(null, List.of()); error = "Could not read the message: " + e.getClass().getSimpleName(); }
        if (error == null && parsed.specimens().isEmpty()) error = "No specimen with results in the message.";
        var now = clock.instant();
        jdbc.sql("INSERT INTO lab_analyser_message (id, tenant_id, analyser_id, received_at, control_id, raw, error) VALUES (?, ?, ?, ?, ?, ?, ?)")
            .params(messageId, k.get().tenant(), k.get().analyser(), Timestamp.from(now), parsed.controlId() == null ? null : trim(parsed.controlId(), 64),
                trim(raw, 200000), error).update();
        jdbc.sql("UPDATE lab_analyser SET last_message_at = ? WHERE id = ?").params(Timestamp.from(now), k.get().analyser()).update();
        int matched = 0;
        String who = a.name() + " (" + a.model() + ")";
        for (var s : parsed.specimens()) {
            if (s.results().isEmpty()) continue;
            UUID specimenId = Ids.newId();
            var item = lab.itemBySample(a.branch(), s.sampleId());
            UUID result = null;
            if (item.isPresent()) {
                // the same message sent again gives the same upload id, so it is saved once
                String uploadId = "an-" + (parsed.controlId() == null ? messageId.toString().substring(24) : parsed.controlId().replaceAll("[^A-Za-z0-9_-]", "")) + "-" + s.sampleId();
                if (uploadId.length() > 64) uploadId = uploadId.substring(0, 64);
                if (uploadId.length() < 8) uploadId = (uploadId + "00000000").substring(0, 8);
                result = lab.recordFromAnalyser(k.get().tenant(), a.branch(), item.get(), uploadId, pdf(k.get().tenant(), a.branch(), item.get(), s, who),
                    AnalyserMessages.summary(s.results()), s.results().stream().anyMatch(r -> !r.flag().isEmpty()), "analyser:" + k.get().analyser(), who).orElse(null);
                TenantScope.apply(jdbc, k.get().tenant());
            }
            jdbc.sql("INSERT INTO lab_analyser_specimen (id, tenant_id, message_id, sample_id, results, order_item_id, result_id) VALUES (?, ?, ?, ?, ?::jsonb, ?, ?)")
                .params(specimenId, k.get().tenant(), messageId, trim(s.sampleId(), 40), JSON.writeValueAsString(s.results()), result == null ? null : item.get(), result).update();
            if (result != null) matched++;
        }
        audit.recordSystem(k.get().tenant(), "lab-analyser", "lab.analyser_message", "lab_analyser", k.get().analyser(),
            Map.of("specimens", parsed.specimens().size(), "matched", matched));
        boolean ok = error == null;
        var ingest = new Ingest(messageId, parsed.specimens().size(), matched);
        return Optional.of(new Answer(ingest, a.protocol().equals("HL7") ? AnalyserMessages.hl7Ack(parsed.controlId(), ok, error) : (ok ? "OK" : "ERROR " + error)));
    }

    // ---------------------------------------------------------------- not matched

    @Transactional(readOnly = true)
    public List<Unmatched> unmatched(CurrentUser user, UUID branch) {
        if (!Access.can(user, Permission.LAB_RESULT_UPLOAD, branch)) Access.require(user, Permission.LAB_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return jdbc.sql("""
                SELECT s.id, a.name, m.received_at, s.sample_id, s.results::text FROM lab_analyser_specimen s JOIN lab_analyser_message m ON m.id = s.message_id
                  JOIN lab_analyser a ON a.id = m.analyser_id
                 WHERE a.facility_id = ? AND s.order_item_id IS NULL AND NOT EXISTS (SELECT 1 FROM lab_analyser_attach x WHERE x.specimen_id = s.id)
                   AND m.received_at > now() - interval '30 days' ORDER BY m.received_at DESC LIMIT 100""").param(branch)
            .query((rs, n) -> new Unmatched(rs.getObject(1, UUID.class), rs.getString(2), rs.getTimestamp(3).toInstant(), rs.getString(4), values(rs.getString(5)))).list();
    }

    @Transactional
    public Unmatched attach(CurrentUser user, UUID branch, UUID specimenId, Attach in) {
        if (!Access.can(user, Permission.LAB_RESULT_UPLOAD, branch)) Access.require(user, Permission.LAB_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        var u = unmatched(user, branch).stream().filter(x -> x.id().equals(specimenId)).findFirst()
            .orElseThrow(() -> new UserError("specimen-not-found", "That result is not waiting at this branch."));
        UUID item = lab.itemBySample(branch, in.sampleId()).orElseThrow(() -> new UserError("sample-not-found", "No open test at this branch has that sample id."));
        var results = u.values().stream().map(v -> new AnalyserMessages.Result(v.code(), v.name(), v.value(), v.units(), v.range(), v.flag())).toList();
        var s = new AnalyserMessages.Specimen(in.sampleId().toUpperCase(Locale.ROOT), results);
        UUID result = lab.recordFromAnalyser(user.tenantId(), branch, item, "at-" + specimenId.toString().replace("-", "").substring(0, 24),
                pdf(user.tenantId(), branch, item, s, u.analyser()), AnalyserMessages.summary(results), results.stream().anyMatch(r -> !r.flag().isEmpty()),
                user.userId(), StaffNames.of(user) + " for " + u.analyser())
            .orElseThrow(() -> new UserError("sample-not-found", "No open test at this branch has that sample id."));
        TenantScope.apply(jdbc, user.tenantId());
        jdbc.sql("INSERT INTO lab_analyser_attach (specimen_id, tenant_id, order_item_id, result_id, attached_at, attached_by, attached_name) VALUES (?, ?, ?, ?, ?, ?, ?)")
            .params(specimenId, user.tenantId(), item, result, Timestamp.from(clock.instant()), user.userId(), StaffNames.of(user)).update();
        audit.record("lab.analyser_attached", "lab_result", result, branch, Map.of("specimen", specimenId.toString(), "sample", u.sampleId()));
        return u;
    }

    // ---------------------------------------------------------------- helpers

    private byte[] pdf(UUID tenant, UUID branch, UUID item, AnalyserMessages.Specimen s, String analyser) {
        record P(String test, String name, String mrn, LocalDate birth, String sex) {}
        var p = jdbc.sql("""
                SELECT i.test_name, pt.full_name, pt.mrn, pt.birth_date, pt.sex FROM lab_order_item i JOIN lab_order o ON o.id = i.order_id JOIN patient pt ON pt.id = o.patient_id
                 WHERE i.id = ?""").param(item)
            .query((rs, n) -> new P(rs.getString(1), rs.getString(2), rs.getString(3), rs.getObject(4, LocalDate.class), rs.getString(5))).single();
        var h = facilities.header(tenant, branch).orElse(new Facilities.Header("", "", ""));
        TenantScope.apply(jdbc, tenant);
        String age = p.birth() == null ? "" : String.valueOf(Period.between(p.birth(), new IstClock(clock).today()).getYears());
        var sheet = new LabReportSheet(new LabReportSheet.Hospital(h.hospital(), h.branch(), h.city()),
            new LabReportSheet.Patient(p.name(), p.mrn() == null ? "" : p.mrn(), age, p.sex() == null ? "" : p.sex().substring(0, 1)), p.test(),
            LabOrders.sampleId(item), analyser, WHEN.format(clock.instant().atZone(IstClock.IST)),
            s.results().stream().map(r -> new LabReportSheet.Row(r.code(), r.name(), r.value(), r.units() == null ? "" : r.units(),
                r.range() == null ? "" : r.range(), r.flag())).toList(), s.results().stream().anyMatch(r -> !r.flag().isEmpty()));
        return documents.labReport(sheet, Lang.EN).pdf();
    }

    private static List<Value> values(String json) {
        var list = JSON.readValue(json, AnalyserMessages.Result[].class);
        return Arrays.stream(list).map(r -> new Value(r.code(), r.name(), r.value(), r.units(), r.range(), r.flag())).toList();
    }

    Analyser view(UUID id) {
        return jdbc.sql("SELECT id, name, model, protocol, active, last_message_at, created_at, created_name FROM lab_analyser WHERE id = ?").param(id)
            .query((rs, n) -> new Analyser(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), Protocol.valueOf(rs.getString(4)), rs.getBoolean(5),
                rs.getTimestamp(6) == null ? null : rs.getTimestamp(6).toInstant(), rs.getTimestamp(7).toInstant(), rs.getString(8))).single();
    }

    static String sha256(String s) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    private static String trim(String s, int max) { return s.length() <= max ? s : s.substring(0, max); }
}
