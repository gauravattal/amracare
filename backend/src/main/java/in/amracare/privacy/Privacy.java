package in.amracare.privacy;

import in.amracare.audit.AuditLog;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.identity.StaffNames;
import in.amracare.patient.PatientRecords;
import in.amracare.patient.PatientTypes.AppAccess;
import in.amracare.privacy.PrivacyDtos.*;
import in.amracare.shared.IstClock;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * DEV-045 (handbook 9ac): the DPDP privacy notice, consent by purpose and data-rights requests.
 * <ul>
 *   <li>Notice: the hospital's privacy contact and policy (PRIVACY_MANAGE), then a published notice in English,
 *       Marathi and Hindi (a new version replaces it; versions are never changed).</li>
 *   <li>Consent: an insert-only ledger per patient and purpose. CARE is recorded when the desk gives the notice;
 *       service MESSAGES are sent unless withdrawn; OFFERS only after an explicit yes. Withdrawal is at the desk or in
 *       the patient app. Withdrawing care is an erasure request.</li>
 *   <li>Requests: access, correction, erasure, grievance and nominee, due 90 days after they arrive. The desk or the
 *       patient app records them; PRIVACY_MANAGE answers them, never without an identity check. An erasure removes the
 *       contact details, ends app access and messages, and keeps health and billing records until the law allows.</li>
 * </ul>
 */
@Service
public class Privacy {
    static final int DAYS_TO_ANSWER = 90;
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final AuditLog audit;
    private final PatientRecords records;
    private final Clock clock;

    Privacy(JdbcClient jdbc, PlatformTransactionManager txm, AuditLog audit, PatientRecords records, Clock clock) {
        this.jdbc = jdbc; this.tx = new TransactionTemplate(txm); this.audit = audit; this.records = records; this.clock = clock;
    }

    private LocalDate today() { return new IstClock(clock).today(); }

    // ================================================================ settings and notice

    @Transactional
    public Optional<PrivacySettings> settings(CurrentUser user, UUID branch) {
        Access.require(user, Permission.PRIVACY_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return loadSettings();
    }

    private Optional<PrivacySettings> loadSettings() {
        return jdbc.sql("SELECT officer_name, officer_phone, officer_email, website, record_years, bill_years, processors FROM privacy_setting")
            .query((rs, n) -> new PrivacySettings(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getInt(5), rs.getInt(6), rs.getString(7)))
            .optional();
    }

    @Transactional
    public PrivacySettings saveSettings(CurrentUser user, UUID branch, PrivacySettings in) {
        String userName = StaffNames.of(user);
        Access.require(user, Permission.PRIVACY_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        String website = in.website() == null || in.website().isBlank() ? null : in.website().strip();
        jdbc.sql("""
                INSERT INTO privacy_setting (tenant_id, officer_name, officer_phone, officer_email, website, record_years, bill_years, processors, updated_at, updated_by, updated_name)
                VALUES (current_tenant(), :name, :phone, :email, :web, :rec, :bill, :proc, :at, :by, :byName)
                ON CONFLICT (tenant_id) DO UPDATE SET officer_name = EXCLUDED.officer_name, officer_phone = EXCLUDED.officer_phone,
                    officer_email = EXCLUDED.officer_email, website = EXCLUDED.website, record_years = EXCLUDED.record_years,
                    bill_years = EXCLUDED.bill_years, processors = EXCLUDED.processors, updated_at = EXCLUDED.updated_at,
                    updated_by = EXCLUDED.updated_by, updated_name = EXCLUDED.updated_name""")
            .param("name", in.officerName().strip()).param("phone", in.officerPhone()).param("email", in.officerEmail().strip()).param("web", website)
            .param("rec", in.recordYears()).param("bill", in.billYears()).param("proc", in.processors().strip())
            .param("at", Timestamp.from(clock.instant())).param("by", user.userId()).param("byName", userName).update();
        audit.record("privacy.settings_changed", "tenant", user.tenantId(), branch, Map.of("officer", in.officerName().strip()));
        return loadSettings().orElseThrow();
    }

    /** The published notice, or (before the first) AmraCare's template filled with the hospital's details. */
    @Transactional
    public PrivacyNotice notice(CurrentUser user, UUID branch) {
        Access.require(user, Permission.PRIVACY_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        var s = loadSettings();
        Integer version = currentVersion();
        if (version != null) {
            Map<String, String> t = texts(version);
            var meta = jdbc.sql("SELECT published_at, published_name FROM privacy_notice WHERE version = ? LIMIT 1").param(version)
                .query((rs, n) -> new Object[]{rs.getTimestamp(1).toInstant(), rs.getString(2)}).single();
            return new PrivacyNotice(version, (Instant) meta[0], (String) meta[1], t.get("en"), t.get("mr"), t.get("hi"), s.isPresent());
        }
        Map<String, String> values = values(s.orElse(null));
        return new PrivacyNotice(null, null, null, NoticeTemplate.fill(NoticeTemplate.TEXT.get("en"), values),
            NoticeTemplate.fill(NoticeTemplate.TEXT.get("mr"), values), NoticeTemplate.fill(NoticeTemplate.TEXT.get("hi"), values), s.isPresent());
    }

    private Map<String, String> values(PrivacySettings s) {
        String hospital = jdbc.sql("SELECT name FROM tenant WHERE id = current_tenant()").query(String.class).optional().orElse("{hospital}");
        if (s == null) return Map.of("hospital", hospital);
        return Map.of("hospital", hospital, "officer", s.officerName(), "phone", s.officerPhone(), "email", s.officerEmail(),
            "website", s.website() == null ? "AmraCare app" : s.website(), "recordYears", String.valueOf(s.recordYears()),
            "billYears", String.valueOf(s.billYears()), "processors", s.processors());
    }

    @Transactional
    public PrivacyNotice publish(CurrentUser user, UUID branch, PublishNotice in) {
        String userName = StaffNames.of(user);
        Access.require(user, Permission.PRIVACY_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        if (loadSettings().isEmpty()) throw new UserError("privacy-settings-missing", "Save the grievance officer and the retention periods first.");
        for (String text : List.of(in.en(), in.mr(), in.hi()))
            if (text.matches("(?s).*\\{(hospital|officer|phone|email|website|recordYears|billYears|processors)}.*"))
                throw new UserError("notice-placeholders", "Fill in every {…} in the notice before publishing it.");
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtext('privacy-notice:' || current_tenant()))").query().listOfRows();
        Integer last = currentVersion();
        int version = last == null ? 1 : last + 1;
        Timestamp at = Timestamp.from(clock.instant());
        for (var e : Map.of("en", in.en(), "mr", in.mr(), "hi", in.hi()).entrySet())
            jdbc.sql("INSERT INTO privacy_notice (tenant_id, version, lang, body, published_at, published_by, published_name) VALUES (current_tenant(), ?, ?, ?, ?, ?, ?)")
                .params(version, e.getKey(), e.getValue().strip(), at, user.userId(), userName).update();
        audit.record("privacy.notice_published", "tenant", user.tenantId(), branch, Map.of("version", version));
        return notice(user, branch);
    }

    private Integer currentVersion() {
        return jdbc.sql("SELECT max(version) FROM privacy_notice").query(Integer.class).optional().orElse(null);
    }

    private Map<String, String> texts(int version) {
        Map<String, String> t = new HashMap<>();
        jdbc.sql("SELECT lang, body FROM privacy_notice WHERE version = ?").param(version).query((rs, n) -> t.put(rs.getString(1), rs.getString(2))).list();
        return t;
    }

    /** The published notice in one language as a page to print or show (PATIENT_READ: the desk gives it). */
    @Transactional
    public String noticePage(CurrentUser user, UUID branch, String lang) {
        Access.require(user, Permission.PATIENT_READ, branch);
        TenantScope.apply(jdbc, user.tenantId());
        Integer v = currentVersion();
        if (v == null) throw new UserError("no-notice", "The hospital has not published its privacy notice yet.");
        String body = texts(v).get(lang);
        if (body == null) throw new UserError("notice-language", "Choose English, Marathi or Hindi.");
        return Pages.notice(body, lang, v);
    }

    // ================================================================ a patient's privacy (desk)

    @Transactional
    public PatientPrivacy patient(CurrentUser user, UUID branch, UUID patientId) {
        Access.require(user, Permission.PATIENT_READ, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return build(patientId);
    }

    @Transactional
    public PatientPrivacy recordConsent(CurrentUser user, UUID branch, UUID patientId, RecordConsent in) {
        String userName = StaffNames.of(user);
        Access.require(user, Permission.PATIENT_REGISTER, branch);
        TenantScope.apply(jdbc, user.tenantId());
        requirePatient(patientId);
        Integer v = currentVersion();
        if (v == null) throw new UserError("no-notice", "The hospital has not published its privacy notice yet.");
        String by = givenByName(in.givenBy(), in.givenByName());
        insertConsent(patientId, Purpose.CARE, ConsentAction.GIVEN, v, in.noticeLang().name(), "DESK", in.givenBy(), by, user.userId(), userName);
        if (Boolean.TRUE.equals(in.offers()))
            insertConsent(patientId, Purpose.OFFERS, ConsentAction.GIVEN, v, in.noticeLang().name(), "DESK", in.givenBy(), by, user.userId(), userName);
        audit.record("privacy.consent_recorded", "patient", patientId, branch, Map.of("noticeVersion", v, "lang", in.noticeLang().name(), "offers", in.offers()));
        return build(patientId);
    }

    @Transactional
    public PatientPrivacy changeConsent(CurrentUser user, UUID branch, UUID patientId, ChangeConsent in) {
        String userName = StaffNames.of(user);
        Access.require(user, Permission.PATIENT_REGISTER, branch);
        TenantScope.apply(jdbc, user.tenantId());
        requirePatient(patientId);
        if (in.purpose() == Purpose.CARE)
            throw new UserError("care-consent", "Consent to care is given with the notice; to withdraw it, record an erasure request.");
        Integer v = null; String lang = null;
        if (in.action() == ConsentAction.GIVEN) {
            v = currentVersion();
            if (v == null) throw new UserError("no-notice", "The hospital has not published its privacy notice yet.");
            if (in.noticeLang() == null) throw new UserError("notice-language", "Say in which language the notice was given.");
            lang = in.noticeLang().name();
        }
        insertConsent(patientId, in.purpose(), in.action(), v, lang, "DESK", in.givenBy(), givenByName(in.givenBy(), in.givenByName()), user.userId(), userName);
        audit.record("privacy.consent_" + in.action().name().toLowerCase(Locale.ROOT), "patient", patientId, branch, Map.of("purpose", in.purpose().name()));
        return build(patientId);
    }

    private static String givenByName(GivenBy by, String name) {
        if (by == GivenBy.SELF) return null;
        if (name == null || name.isBlank()) throw new UserError("given-by-name", "Write the name of the guardian or nominee.");
        return name.strip();
    }

    private void insertConsent(UUID patient, Purpose p, ConsentAction a, Integer version, String lang, String channel, GivenBy by, String byName,
                               String recordedBy, String recordedName) {
        jdbc.sql("""
                INSERT INTO consent_event (id, tenant_id, patient_id, purpose, action, notice_version, notice_lang, channel, given_by, given_by_name, at, recorded_by, recorded_name)
                VALUES (?, current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
            .params(UUID.randomUUID(), patient, p.name(), a.name(), version, lang, channel, by.name(), byName, Timestamp.from(clock.instant()), recordedBy, recordedName)
            .update();
    }

    private void requirePatient(UUID id) {
        if (jdbc.sql("SELECT count(*) FROM patient WHERE id = ?").param(id).query(Long.class).single() == 0)
            throw new UserError("patient-not-found", "No such patient.");
    }

    // ================================================================ requests

    @Transactional
    public DataRequest newRequest(CurrentUser user, UUID branch, UUID patientId, NewDataRequest in) {
        String userName = StaffNames.of(user);
        if (!Access.can(user, Permission.PRIVACY_MANAGE, branch)) Access.require(user, Permission.PATIENT_REGISTER, branch);
        TenantScope.apply(jdbc, user.tenantId());
        requirePatient(patientId);
        UUID id = insertRequest(branch, patientId, in.kind(), in.details(), "DESK", in.madeBy(), givenByName(in.madeBy(), in.madeByName()),
            blankToNull(in.identityCheck()), user.userId(), userName);
        audit.record("privacy.request_received", "data_request", id, branch, Map.of("kind", in.kind().name()));
        return request(id);
    }

    private UUID insertRequest(UUID facility, UUID patient, RequestKind kind, String details, String channel, GivenBy by, String byName,
                               String identity, String receivedBy, String receivedName) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO data_request (id, tenant_id, facility_id, patient_id, kind, details, channel, made_by, made_by_name, identity_check,
                                          received_at, received_by, received_name, due_on, status)
                VALUES (?, current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'OPEN')""")
            .params(id, facility, patient, kind.name(), details.strip(), channel, by.name(), byName, identity, Timestamp.from(clock.instant()),
                receivedBy, receivedName, Date.valueOf(today().plusDays(DAYS_TO_ANSWER))).update();
        return id;
    }

    private static String blankToNull(String s) { return s == null || s.isBlank() ? null : s.strip(); }

    /** Requests at the branch: open ones first, soonest due first (PRIVACY_MANAGE). */
    @Transactional
    public List<DataRequest> requests(CurrentUser user, UUID branch, boolean openOnly) {
        Access.require(user, Permission.PRIVACY_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return jdbc.sql(REQUEST_SQL + " WHERE r.facility_id = :branch" + (openOnly ? " AND r.status = 'OPEN'" : "")
                + " ORDER BY (r.status = 'OPEN') DESC, r.due_on, r.received_at LIMIT 300")
            .param("branch", branch).query(this::requestRow).list();
    }

    @Transactional
    public DataRequest decide(CurrentUser user, UUID branch, UUID id, DecideRequest in) {
        String userName = StaffNames.of(user);
        Access.require(user, Permission.PRIVACY_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        var row = jdbc.sql("SELECT patient_id, kind, status, identity_check FROM data_request WHERE id = ? AND facility_id = ? FOR UPDATE").params(id, branch)
            .query((rs, n) -> new Object[]{rs.getObject(1, UUID.class), RequestKind.valueOf(rs.getString(2)), rs.getString(3), rs.getString(4)})
            .optional().orElseThrow(() -> new UserError("request-not-found", "No such request at this branch."));
        if (!"OPEN".equals(row[2])) throw new UserError("request-decided", "This request has already been answered.");
        if (in.outcome() == RequestStatus.OPEN) throw new UserError("request-outcome", "Choose done or refused.");
        String identity = blankToNull(in.identityCheck()) != null ? blankToNull(in.identityCheck()) : (String) row[3];
        if (identity == null) throw new UserError("identity-not-checked", "Write how the person's identity was checked before answering.");
        UUID patient = (UUID) row[0];
        RequestKind kind = (RequestKind) row[1];
        LocalDate retain = null;
        if (in.outcome() == RequestStatus.DONE && kind == RequestKind.ERASURE) retain = erase(user, patient, userName);
        jdbc.sql("""
                UPDATE data_request SET status = ?, response = ?, identity_check = ?, decided_at = ?, decided_by = ?, decided_name = ?, retain_until = ?
                WHERE id = ?""")
            .params(in.outcome().name(), in.response().strip(), identity, Timestamp.from(clock.instant()), user.userId(), userName,
                retain == null ? null : Date.valueOf(retain), id).update();
        audit.record("privacy.request_" + in.outcome().name().toLowerCase(Locale.ROOT), "data_request", id, branch, Map.of("kind", kind.name()));
        return request(id);
    }

    /**
     * Erasure (s.12(3), s.8(7)): what the law does not need is removed now (contact details, app access through the
     * phone and guardian links, messages and offers); health and billing records stay until the longer of the
     * hospital's record and bill periods, counted from today, and are erased then (handbook 16.3: the erasing job).
     */
    private LocalDate erase(CurrentUser user, UUID patient, String userName) {
        var s = loadSettings().orElseThrow(() -> new UserError("privacy-settings-missing", "Save the retention periods first."));
        LocalDate until = today().plusYears(Math.max(s.recordYears(), s.billYears()));
        Instant now = clock.instant();
        jdbc.sql("""
                UPDATE patient SET phone = NULL, phone_relation = NULL, locality = NULL, restricted_at = ?, erase_after = ?,
                                   updated_at = ?, version = version + 1 WHERE id = ?""")
            .params(Timestamp.from(now), Date.valueOf(until), Timestamp.from(now), patient).update();
        jdbc.sql("UPDATE patient_link SET ended_at = ?, ended_by = ?, end_reason = 'Erasure request' WHERE patient_id = ? AND ended_at IS NULL")
            .params(Timestamp.from(now), user.userId(), patient).update();
        for (Purpose p : List.of(Purpose.MESSAGES, Purpose.OFFERS))
            insertConsent(patient, p, ConsentAction.WITHDRAWN, null, null, "REQUEST", GivenBy.SELF, null, user.userId(), userName);
        return until;
    }

    /** The answer to an access request: a summary of the data held and who it was shared with (s.11), as a page. */
    @Transactional
    public String summaryPage(CurrentUser user, UUID branch, UUID requestId) {
        Access.require(user, Permission.PRIVACY_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        var r = jdbc.sql("SELECT patient_id FROM data_request WHERE id = ? AND facility_id = ?").params(requestId, branch).query(UUID.class).optional()
            .orElseThrow(() -> new UserError("request-not-found", "No such request at this branch."));
        return Pages.summary(summary(r), loadSettings().orElse(null), today());
    }

    record Summary(Map<String, Object> patient, String hospital, Map<String, Long> counts, List<String> links, List<ConsentEvent> consents,
                   Instant first, Instant last) {}

    private Summary summary(UUID patient) {
        Map<String, Object> p = jdbc.sql("""
                SELECT full_name, mrn, sex, birth_date, phone, locality, preferred_language, created_at, restricted_at FROM patient WHERE id = ?""")
            .param(patient).query().singleRow();
        Map<String, Long> counts = new LinkedHashMap<>();
        for (var e : Map.of("visits", "encounter", "prescriptions", "prescription", "labOrders", "lab_order", "bills", "bill",
                "payments", "payment", "messages", "notification_message", "appMessages", "app_message").entrySet())
            counts.put(e.getKey(), jdbc.sql("SELECT count(*) FROM " + e.getValue() + " WHERE patient_id = ?").param(patient).query(Long.class).single());
        List<String> links = jdbc.sql("""
                SELECT coalesce(name, '') || ' (' || relation || CASE WHEN guardian THEN ', guardian' ELSE '' END
                       || CASE WHEN ended_at IS NULL THEN '' ELSE ', ended' END || ')' FROM patient_link WHERE patient_id = ? ORDER BY created_at""")
            .param(patient).query(String.class).list();
        var span = jdbc.sql("SELECT min(care_started_at), max(care_started_at) FROM encounter WHERE patient_id = ?").param(patient)
            .query((rs, n) -> new Instant[]{ts(rs, 1), ts(rs, 2)}).single();
        String hospital = jdbc.sql("SELECT name FROM tenant WHERE id = current_tenant()").query(String.class).single();
        return new Summary(p, hospital, counts, links, history(patient), span[0], span[1]);
    }

    private static Instant ts(ResultSet rs, int i) throws SQLException { var t = rs.getTimestamp(i); return t == null ? null : t.toInstant(); }

    // ================================================================ building the answers

    private static final String REQUEST_SQL = """
            SELECT r.*, p.full_name, p.mrn FROM data_request r JOIN patient p ON p.id = r.patient_id""";

    private DataRequest request(UUID id) {
        return jdbc.sql(REQUEST_SQL + " WHERE r.id = :id").param("id", id).query(this::requestRow).single();
    }

    private DataRequest requestRow(ResultSet rs, int n) throws SQLException {
        LocalDate due = rs.getObject("due_on", LocalDate.class);
        var retain = rs.getObject("retain_until", LocalDate.class);
        return new DataRequest(rs.getObject("id", UUID.class), rs.getObject("patient_id", UUID.class), rs.getString("full_name"), rs.getString("mrn"),
            RequestKind.valueOf(rs.getString("kind")), rs.getString("details"), rs.getString("channel"), GivenBy.valueOf(rs.getString("made_by")),
            rs.getString("made_by_name"), rs.getString("identity_check"), rs.getTimestamp("received_at").toInstant(), rs.getString("received_name"),
            due, (int) ChronoUnit.DAYS.between(today(), due), RequestStatus.valueOf(rs.getString("status")), rs.getString("response"),
            ts(rs, rs.findColumn("decided_at")), rs.getString("decided_name"), retain);
    }

    private List<ConsentEvent> history(UUID patient) {
        return jdbc.sql("""
                SELECT id, purpose, action, notice_version, notice_lang, channel, given_by, given_by_name, at, recorded_name
                FROM consent_event WHERE patient_id = ? ORDER BY seq DESC""").param(patient)
            .query((rs, n) -> new ConsentEvent(rs.getObject(1, UUID.class), Purpose.valueOf(rs.getString(2)), ConsentAction.valueOf(rs.getString(3)),
                (Integer) rs.getObject(4), rs.getString(5), rs.getString(6), GivenBy.valueOf(rs.getString(7)), rs.getString(8),
                rs.getTimestamp(9).toInstant(), rs.getString(10))).list();
    }

    /** Builds the patient's privacy inside the current tenant scope. */
    private PatientPrivacy build(UUID patientId) {
        var p = jdbc.sql("SELECT full_name, restricted_at, erase_after FROM patient WHERE id = ?").param(patientId)
            .query((rs, n) -> new Object[]{rs.getString(1), rs.getTimestamp(2), rs.getObject(3, LocalDate.class)}).optional()
            .orElseThrow(() -> new UserError("patient-not-found", "No such patient."));
        List<ConsentEvent> history = history(patientId);
        Integer version = currentVersion();
        List<ConsentState> states = new ArrayList<>();
        for (Purpose purpose : Purpose.values()) {
            var latest = history.stream().filter(e -> e.purpose() == purpose).findFirst();
            String state = latest.map(e -> e.action().name())
                .orElse(purpose == Purpose.MESSAGES ? "DEFAULT" : "NONE");   // service messages go unless withdrawn (s.7(a))
            states.add(new ConsentState(purpose, state, latest.map(ConsentEvent::at).orElse(null), latest.map(ConsentEvent::noticeVersion).orElse(null),
                latest.map(ConsentEvent::noticeLang).orElse(null)));
        }
        boolean given = version != null && history.stream().anyMatch(e -> e.purpose() == Purpose.CARE && e.action() == ConsentAction.GIVEN
            && Objects.equals(e.noticeVersion(), version));
        var requests = jdbc.sql(REQUEST_SQL + " WHERE r.patient_id = :id ORDER BY r.received_at DESC").param("id", patientId).query(this::requestRow).list();
        var s = loadSettings();
        String hospital = jdbc.sql("SELECT name FROM tenant WHERE id = current_tenant()").query(String.class).single();
        return new PatientPrivacy(patientId, (String) p[0], hospital, version, given, p[1] != null, (LocalDate) p[2], states, history, requests,
            s.map(PrivacySettings::officerName).orElse(null), s.map(PrivacySettings::officerPhone).orElse(null), s.map(PrivacySettings::officerEmail).orElse(null));
    }

    // ================================================================ patient app (verified phone)

    private record AppRecord(UUID tenant, UUID patient, AppAccess access, String lang, UUID facility) {}

    /** The records the verified phone may open, each with its hospital. phone must come from a verified patient token. */
    private List<AppRecord> appRecords(String verifiedPhone) {
        List<AppRecord> out = new ArrayList<>();
        for (var r : records.forVerifiedPhone(verifiedPhone)) {
            var t = records.tenantOf(verifiedPhone, r.id());
            t.ifPresent(x -> out.add(new AppRecord(x.tenantId(), r.id(), r.access(), x.language(), x.facilityId())));
        }
        return out;
    }

    private AppRecord appRecord(String verifiedPhone, UUID patientId) {
        return appRecords(verifiedPhone).stream().filter(r -> r.patient().equals(patientId)).findFirst()
            .orElseThrow(() -> new UserError("patient-not-found", "This record is not open to your mobile number."));
    }

    public List<AppPrivacy> appPrivacy(String verifiedPhone) {
        List<AppPrivacy> out = new ArrayList<>();
        for (AppRecord r : appRecords(verifiedPhone)) {
            out.add(tx.execute(s -> {
                TenantScope.apply(jdbc, r.tenant());
                Integer v = currentVersion();
                String notice = v == null ? null : texts(v).get(r.lang());
                return new AppPrivacy(build(r.patient()), notice);
            }));
        }
        return out;
    }

    public AppPrivacy appConsent(String verifiedPhone, UUID patientId, AppConsent in) {
        AppRecord r = appRecord(verifiedPhone, patientId);
        if (in.purpose() == Purpose.CARE)
            throw new UserError("care-consent", "Consent to care is given with the notice; to withdraw it, ask for erasure.");
        return tx.execute(s -> {
            TenantScope.apply(jdbc, r.tenant());
            Integer v = null; String lang = null;
            if (in.action() == ConsentAction.GIVEN) {
                v = currentVersion();
                if (v == null) throw new UserError("no-notice", "The hospital has not published its privacy notice yet.");
                lang = r.lang();
            }
            GivenBy by = r.access() == AppAccess.GUARDIAN ? GivenBy.GUARDIAN : GivenBy.SELF;
            insertConsent(r.patient(), in.purpose(), in.action(), v, lang, "APP", by, by == GivenBy.SELF ? null : "Guardian " + verifiedPhone,
                "patient-app:" + verifiedPhone, "Patient app");
            Integer ver = currentVersion();
            return new AppPrivacy(build(r.patient()), ver == null ? null : texts(ver).get(r.lang()));
        });
    }

    public DataRequest appRequest(String verifiedPhone, UUID patientId, AppRequest in) {
        AppRecord r = appRecord(verifiedPhone, patientId);
        return tx.execute(s -> {
            TenantScope.apply(jdbc, r.tenant());
            UUID facility = r.facility() != null ? r.facility()
                : jdbc.sql("SELECT id FROM facility ORDER BY created_at, id LIMIT 1").query(UUID.class).single();
            GivenBy by = r.access() == AppAccess.GUARDIAN ? GivenBy.GUARDIAN : GivenBy.SELF;
            UUID id = insertRequest(facility, r.patient(), in.kind(), in.details(), "APP", by, by == GivenBy.SELF ? null : "Guardian " + verifiedPhone,
                "Signed in to the AmraCare app with the verified mobile number " + verifiedPhone, "patient-app:" + verifiedPhone, "Patient app");
            return request(id);
        });
    }
}
