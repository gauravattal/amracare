package in.amracare.clinical;

import in.amracare.audit.AuditLog;
import in.amracare.clinical.EncounterDtos.*;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.identity.StaffNames;
import in.amracare.opd.QueueDtos;
import in.amracare.opd.TokenQueue;
import in.amracare.patient.PatientRegistry;
import in.amracare.shared.Ids;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * DEV-030 OPD encounters and versioned clinical notes (handbook 9m). The doctor (CONSULT_WRITE) starts an encounter for
 * a token; its care time is fixed then. Every save adds a note version: drafts, the signature, and amendments of a
 * signed note. Nothing is ever changed or deleted (the database grants no UPDATE or DELETE), so a signed version stays
 * exactly as signed. EC-21: the note shows the care time and the signing time; any save more than 24 hours after care,
 * and any change to a signed note, needs a reason. Reading needs PATIENT_READ_CLINICAL or CONSULT_WRITE. Audited.
 */
@Service
public class Encounters {
    static final Duration LATE = Duration.ofHours(24);
    private final JdbcClient jdbc;
    private final TokenQueue queue;
    private final PatientRegistry patients;
    private final AuditLog audit;
    private final Clock clock;

    Encounters(JdbcClient jdbc, TokenQueue queue, PatientRegistry patients, AuditLog audit, Clock clock) {
        this.jdbc = jdbc; this.queue = queue; this.patients = patients; this.audit = audit; this.clock = clock;
    }

    /** One encounter per token: starting again returns the one already started. */
    @Transactional
    public Encounter start(CurrentUser user, StartEncounter in) {
        String key = queue.sessionKeyOfToken(user.tenantId(), in.tokenId())
            .orElseThrow(() -> new UserError("token-not-found", "That token was not found."));
        var lineup = queue.lineup(user.tenantId(), key).orElseThrow();
        var session = lineup.session();
        Access.require(user, Permission.CONSULT_WRITE, session.facilityId());
        var token = queue.token(user.tenantId(), in.tokenId()).orElseThrow();
        if (token.status() == QueueDtos.TokenStatus.CANCELLED || token.status() == QueueDtos.TokenStatus.MOVED)
            throw new UserError("token-finished", "This token was removed or moved; use the patient's current token.");
        TenantScope.apply(jdbc, user.tenantId());
        UUID existing = jdbc.sql("SELECT id FROM encounter WHERE queue_token_id = ?").param(in.tokenId()).query(UUID.class).optional().orElse(null);
        if (existing != null) return get(user, existing);
        UUID id = Ids.newId();
        try {
            jdbc.sql("""
                INSERT INTO encounter (id, tenant_id, facility_id, patient_id, queue_token_id, session_key, doctor_name, care_started_at, started_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(id, user.tenantId(), session.facilityId(), token.patientId(), in.tokenId(), key, session.doctorName(),
                    Timestamp.from(clock.instant()), user.userId()).update();
        } catch (DuplicateKeyException e) {                     // two clicks at once: the other one won
            return get(user, jdbc.sql("SELECT id FROM encounter WHERE queue_token_id = ?").param(in.tokenId()).query(UUID.class).single());
        }
        audit.record("encounter.started", "encounter", id, session.facilityId(), Map.of("patient", token.patientId().toString(), "token", in.tokenId().toString()));
        return get(user, id);
    }

    @Transactional
    public Encounter save(CurrentUser user, UUID encounterId, SaveNote in) {
        TenantScope.apply(jdbc, user.tenantId());
        Head h = head(encounterId);
        Access.require(user, Permission.CONSULT_WRITE, h.facilityId());
        List<NoteVersion> versions = versions(encounterId);
        int latest = versions.isEmpty() ? 0 : versions.getFirst().version();
        if (in.baseVersion() != latest)
            throw new UserError("note-changed", "Someone else saved this note just now. Look at the newest version and try again.");
        NoteText text = clean(in.text());
        if (text == null) throw new UserError("note-empty", "Write something in the note first.");
        boolean wasSigned = versions.stream().anyMatch(v -> v.status() == NoteStatus.SIGNED);
        String reason = in.reason() == null || in.reason().isBlank() ? null : in.reason().strip();
        if (reasonNeeded(h.careStartedAt(), wasSigned) && reason == null)
            throw new UserError("reason-required", wasSigned
                ? "This note is signed. Give a reason for the change; the signed version stays as it was."
                : "More than 24 hours have passed since the visit. Give a reason for writing the note now.");
        boolean sign = Boolean.TRUE.equals(in.sign());
        if (wasSigned && !sign)
            throw new UserError("amend-must-sign", "A signed note can only be changed by signing the change (an amendment).");
        if (wasSigned && same(versions.getFirst().text(), text))
            throw new UserError("note-unchanged", "Nothing was changed.");
        try {
          jdbc.sql("""
            INSERT INTO clinical_note_version (id, tenant_id, encounter_id, version, status, chief_complaint, history, examination,
                                               diagnosis, plan, follow_up, written_at, written_by, written_by_name, reason)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
            .params(Ids.newId(), user.tenantId(), encounterId, latest + 1, sign ? "SIGNED" : "DRAFT", text.chiefComplaint(),
                text.history(), text.examination(), text.diagnosis(), text.plan(), text.followUp(), Timestamp.from(clock.instant()),
                user.userId(), StaffNames.of(user), reason)
            .update();
        } catch (DuplicateKeyException e) {   // two saves at once: UNIQUE (encounter_id, version) lets only one through
            throw new UserError("note-changed", "Someone else saved this note just now. Look at the newest version and try again.");
        }
        String action = sign ? (wasSigned ? "note.amended" : "note.signed") : "note.saved";
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("patient", h.patientId().toString());
        details.put("version", latest + 1);
        if (reason != null) details.put("reason", reason);
        audit.record(action, "encounter", encounterId, h.facilityId(), details);
        return get(user, encounterId);
    }

    @Transactional
    public Encounter get(CurrentUser user, UUID id) {
        TenantScope.apply(jdbc, user.tenantId());
        Head h = head(id);
        requireRead(user, h.facilityId());
        var p = patients.clinicalFacts(user.tenantId(), h.patientId()).orElseThrow();
        TenantScope.apply(jdbc, user.tenantId());
        List<NoteVersion> versions = versions(id);
        NoteVersion current = versions.isEmpty() ? null : versions.getFirst();
        NoteVersion signed = versions.stream().filter(v -> v.status() == NoteStatus.SIGNED).findFirst().orElse(null);
        return new Encounter(id, h.patientId(), p.fullName(), p.number(), h.tokenId(), h.sessionKey(), h.facilityId(), h.doctorName(),
            h.careStartedAt(), h.startedBy(), state(versions), current, signed, versions, reasonNeeded(h.careStartedAt(), signed != null));
    }

    /** The encounter of a token, if one was started. */
    @Transactional
    public Optional<Encounter> byToken(CurrentUser user, UUID tokenId) {
        TenantScope.apply(jdbc, user.tenantId());
        return jdbc.sql("SELECT id FROM encounter WHERE queue_token_id = ?").param(tokenId).query(UUID.class).optional().map(id -> get(user, id));
    }

    /** A patient's visits, newest first (all branches of the hospital). */
    @Transactional
    public List<EncounterSummary> forPatient(CurrentUser user, UUID branch, UUID patientId, int limit) {
        requireRead(user, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return summaries(jdbc.sql("SELECT id FROM encounter WHERE patient_id = ? ORDER BY care_started_at DESC LIMIT ?")
            .params(patientId, Math.max(1, Math.min(limit, 100))).query(UUID.class).list(), user);
    }

    /** EC-21: visits at this branch whose note is not signed yet (none written, or a draft), oldest first. */
    @Transactional
    public List<EncounterSummary> unsigned(CurrentUser user, UUID branch) {
        Access.require(user, Permission.CONSULT_WRITE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return summaries(jdbc.sql("""
                SELECT e.id FROM encounter e WHERE e.facility_id = ? AND NOT EXISTS
                  (SELECT 1 FROM clinical_note_version v WHERE v.encounter_id = e.id AND v.status = 'SIGNED')
                ORDER BY e.care_started_at LIMIT 200""").param(branch).query(UUID.class).list(), user);
    }

    /** For the doctor's desk: the state of each token's note (tokens without an encounter are left out). */
    Map<UUID, NoteState> statesForTokens(UUID tenantId, Collection<UUID> tokenIds) {
        if (tokenIds.isEmpty()) return Map.of();
        TenantScope.apply(jdbc, tenantId);
        Map<UUID, NoteState> out = new HashMap<>();
        for (UUID t : tokenIds) {
            jdbc.sql("SELECT id FROM encounter WHERE queue_token_id = ?").param(t).query(UUID.class).optional()
                .ifPresent(e -> out.put(t, state(versions(e))));
        }
        return out;
    }

    // ---------------------------------------------------------------- helpers

    record Head(UUID id, UUID patientId, UUID tokenId, String sessionKey, UUID facilityId, String doctorName,
                        Instant careStartedAt, String startedBy) {}

    /** DEV-032: the text of the visit's note in force (newest signed version), for the printed prescription. */
    Optional<NoteText> signedNote(UUID encounterId) {
        return versions(encounterId).stream().filter(v -> v.status() == NoteStatus.SIGNED).findFirst().map(NoteVersion::text);
    }

    /** The visit's fixed facts; the caller has applied the tenant scope. */
    Head head(UUID id) {
        return jdbc.sql("SELECT * FROM encounter WHERE id = ?").param(id).query((rs, n) -> new Head(rs.getObject("id", UUID.class),
                rs.getObject("patient_id", UUID.class), rs.getObject("queue_token_id", UUID.class), rs.getString("session_key"),
                rs.getObject("facility_id", UUID.class), rs.getString("doctor_name"), rs.getTimestamp("care_started_at").toInstant(),
                rs.getString("started_by")))
            .optional().orElseThrow(() -> new UserError("encounter-not-found", "That visit was not found."));
    }

    private List<NoteVersion> versions(UUID encounterId) {
        return jdbc.sql("SELECT * FROM clinical_note_version WHERE encounter_id = ? ORDER BY version DESC").param(encounterId)
            .query((rs, n) -> version(rs)).list();
    }

    private static NoteVersion version(ResultSet rs) throws SQLException {
        return new NoteVersion(rs.getInt("version"), NoteStatus.valueOf(rs.getString("status")),
            new NoteText(rs.getString("chief_complaint"), rs.getString("history"), rs.getString("examination"),
                rs.getString("diagnosis"), rs.getString("plan"), rs.getString("follow_up")),
            rs.getTimestamp("written_at").toInstant(), rs.getString("written_by"), rs.getString("written_by_name"), rs.getString("reason"));
    }

    private boolean reasonNeeded(Instant careStartedAt, boolean signed) {
        return signed || clock.instant().isAfter(careStartedAt.plus(LATE));
    }

    static NoteState state(List<NoteVersion> newestFirst) {
        if (newestFirst.isEmpty()) return NoteState.EMPTY;
        long signedCount = newestFirst.stream().filter(v -> v.status() == NoteStatus.SIGNED).count();
        if (signedCount == 0) return NoteState.DRAFT;
        return signedCount > 1 ? NoteState.AMENDED : NoteState.SIGNED;
    }

    private List<EncounterSummary> summaries(List<UUID> ids, CurrentUser user) {
        List<EncounterSummary> out = new ArrayList<>();
        for (UUID id : ids) {
            Head h = head(id);
            var p = patients.clinicalFacts(user.tenantId(), h.patientId()).orElse(null);
            TenantScope.apply(jdbc, user.tenantId());
            if (p == null) continue;
            List<NoteVersion> v = versions(id);
            NoteVersion signed = v.stream().filter(x -> x.status() == NoteStatus.SIGNED).findFirst().orElse(null);
            NoteVersion shown = signed != null ? signed : v.isEmpty() ? null : v.getFirst();
            out.add(new EncounterSummary(id, h.patientId(), p.fullName(), p.number(), h.doctorName(), h.careStartedAt(), state(v),
                shown == null ? null : shown.text().diagnosis(), signed == null ? null : signed.writtenAt(),
                signed == null ? null : signed.writtenByName(), h.startedBy()));
        }
        return out;
    }

    private static NoteText clean(NoteText t) {
        if (t == null) return null;
        NoteText c = new NoteText(trim(t.chiefComplaint()), trim(t.history()), trim(t.examination()), trim(t.diagnosis()),
            trim(t.plan()), trim(t.followUp()));
        return Arrays.asList(c.chiefComplaint(), c.history(), c.examination(), c.diagnosis(), c.plan(), c.followUp())
            .stream().allMatch(Objects::isNull) ? null : c;
    }

    private static boolean same(NoteText a, NoteText b) { return Objects.equals(a, b); }

    private static String trim(String s) { return s == null || s.isBlank() ? null : s.strip(); }

    private static void requireRead(CurrentUser user, UUID facility) {
        if (!Access.can(user, Permission.CONSULT_WRITE, facility)) Access.require(user, Permission.PATIENT_READ_CLINICAL, facility);
    }
}
