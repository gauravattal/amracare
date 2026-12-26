package in.amracare.ipd;

import in.amracare.audit.AuditLog;
import in.amracare.billing.PatientMoney;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.identity.StaffNames;
import in.amracare.ipd.RunningBillDtos.*;
import in.amracare.notification.NotificationRequest;
import in.amracare.notification.NotificationSettings;
import in.amracare.notification.Notifications;
import in.amracare.shared.Ids;
import in.amracare.shared.IndianMobile;
import in.amracare.shared.Lang;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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
 * DEV-057 the in-patient running bill (handbook 9aq). {@link #compute} is the one place the figures come from: the
 * desk, the family's page and the low-deposit check all call it, so they never disagree. The total is the admission's
 * charge lines (bed days and consumables, reversals included), or with a package (DEV-058) its price and what lies
 * outside it; the deposit held is the patient's unspent advance money
 * at the branch (billing's allocation ledger); left is held less total. Below the branch's level the stay is "low":
 * {@link #check} records each drop (and each recovery) once and tells the family.
 */
@Service
public class RunningBills {
    static final Duration LINK_LIFE = Duration.ofDays(30);
    private static final SecureRandom RANDOM = new SecureRandom();
    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final PatientMoney money;
    private final BedCharges bedCharges;
    private final Packages packages;
    private final Notifications notifications;
    private final NotificationSettings messageSettings;
    private final Clock clock;
    private final String publicUrl;
    private final in.amracare.claims.Preauths preauths;

    RunningBills(JdbcClient jdbc, AuditLog audit, PatientMoney money, BedCharges bedCharges, Packages packages, Notifications notifications, NotificationSettings messageSettings, Clock clock,
                 @Value("${amracare.links.public-url:http://localhost:5173}") String publicUrl, in.amracare.claims.Preauths preauths) {
        this.preauths = preauths;
        this.jdbc = jdbc; this.audit = audit; this.money = money; this.bedCharges = bedCharges; this.packages = packages; this.notifications = notifications; this.messageSettings = messageSettings; this.clock = clock;
        this.publicUrl = publicUrl.replaceAll("/+$", "");
    }

    // ---------------------------------------------------------------- the figures

    record Head(UUID id, UUID facility, String number, UUID patientId, String patientName, String status, Instant admittedAt, String ward, String bed) {}

    Head head(UUID admissionId) {
        return jdbc.sql("""
                SELECT a.id, a.facility_id, a.number, a.patient_id, p.full_name, a.status, a.admitted_at, w.name, b.code
                  FROM admission a JOIN patient p ON p.id = a.patient_id
                  LEFT JOIN bed_assignment s ON s.admission_id = a.id AND s.ended_at IS NULL LEFT JOIN bed b ON b.id = s.bed_id LEFT JOIN ward w ON w.id = b.ward_id
                 WHERE a.id = ?""").param(admissionId)
            .query((rs, n) -> new Head(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getObject(4, UUID.class), rs.getString(5),
                rs.getString(6), rs.getTimestamp(7).toInstant(), rs.getString(8), rs.getString(9))).optional()
            .orElseThrow(() -> new UserError("admission-not-found", "That admission was not found."));
    }

    /** The running bill now. Needs the tenant scope and a transaction. */
    RunningBill compute(Head h) {
        record Sums(long bed, long consumables, long total, int days) {}
        Sums s = jdbc.sql("""
                SELECT coalesce(sum(amount_paise) FILTER (WHERE kind = 'BED'), 0), coalesce(sum(amount_paise) FILTER (WHERE kind = 'CONSUMABLE'), 0),
                       coalesce(sum(amount_paise), 0),
                       count(*) FILTER (WHERE kind = 'BED' AND reverses IS NULL AND NOT EXISTS (SELECT 1 FROM ipd_charge r WHERE r.reverses = c.id))
                  FROM ipd_charge c WHERE admission_id = ?""").param(h.id())
            .query((rs, n) -> new Sums(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getInt(4))).single();
        long held = money.balance(h.facility(), h.patientId());
        var pkg = packages.onStay(h.id()).orElse(null);   // DEV-058: with a package, its price and what lies outside it
        long total = pkg == null ? s.total() : Packages.paise(pkg.price()) + Packages.paise(pkg.outside());
        // DEV-071 (EC-46): with an approval the payer covers up to it; deposits are measured against the patient's share
        var pa = preauths.forStay(h.id()).orElse(null);
        long approved = pa == null ? 0 : preauths.approval(h.id()).map(in.amracare.claims.ClaimDtos.Approval::approvedPaise).orElse(0L);
        long covered = in.amracare.billing.BillMath.payerShare(total, 0, approved);
        RunningBillDtos.Cover cover = pa == null ? null : new RunningBillDtos.Cover(pa.payer().name(), pa.status(), pa.requested(), Beds.rupees(approved),
            Beds.rupees(covered), Beds.rupees(total - covered), approved > 0 && total * 10 >= approved * 9 && total <= approved, approved > 0 && total > approved);
        long left = held - (total - covered);
        long level = bedCharges.read(h.facility()).lowDepositPaise();
        List<Deposit> deposits = money.advancesSince(h.facility(), h.patientId(), h.admittedAt().minus(Duration.ofDays(1))).stream()
            .map(d -> new Deposit(d.paymentId(), d.receipt(), d.method(), Beds.rupees(d.amountPaise()), d.paidAt(), d.takenBy())).toList();
        boolean noDeposit = deposits.isEmpty() && held <= 0;   // nothing taken yet: shown at the desk, never messaged
        return new RunningBill(h.id(), h.number(), h.patientId(), h.patientName(), h.ward(), h.bed(), h.admittedAt(), s.days(), Beds.rupees(s.bed()),
            Beds.rupees(s.consumables()), Beds.rupees(total), Beds.rupees(held), Beds.rupees(left), Beds.rupees(Math.max(0, -left)),
            !noDeposit && left < level, noDeposit, Beds.rupees(level), deposits, clock.instant(), pkg, cover);
    }

    @Transactional(readOnly = true)
    public RunningBill forDesk(CurrentUser user, UUID branch, UUID admissionId) {
        requireDesk(user, branch, false);
        TenantScope.apply(jdbc, user.tenantId());
        Head h = head(admissionId);
        if (!h.facility().equals(branch)) throw new UserError("admission-not-found", "That admission was not found.");
        return compute(h);
    }

    /** The stays at the branch whose deposit is low now (the latest alert is a drop). */
    @Transactional(readOnly = true)
    public List<LowDeposit> lowDeposits(CurrentUser user, UUID branch) {
        requireDesk(user, branch, false);
        TenantScope.apply(jdbc, user.tenantId());
        return jdbc.sql("""
                SELECT a.id, a.number, p.full_name, b.code, l.left_paise, l.level_paise, l.at FROM admission a JOIN patient p ON p.id = a.patient_id
                  JOIN LATERAL (SELECT * FROM ipd_deposit_alert x WHERE x.admission_id = a.id ORDER BY seq DESC LIMIT 1) l ON l.state = 'LOW'
                  LEFT JOIN bed_assignment s ON s.admission_id = a.id AND s.ended_at IS NULL LEFT JOIN bed b ON b.id = s.bed_id
                 WHERE a.facility_id = ? AND a.status = 'ADMITTED' ORDER BY l.at""").param(branch)
            .query((rs, n) -> new LowDeposit(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4), Beds.rupees(rs.getLong(5)),
                Beds.rupees(rs.getLong(6)), rs.getTimestamp(7).toInstant())).list();
    }

    // ---------------------------------------------------------------- the low-deposit alert

    /**
     * Records a drop below the branch's level (and tells the family) or a return above it, once each; nothing when the
     * state has not changed. Called after charges are posted and by the bed charge job. Needs the tenant scope and a
     * transaction; an advisory lock per admission keeps two callers from recording the same drop.
     */
    @Transactional
    public void check(UUID tenant, UUID admissionId) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtext('ipd-deposit:' || ?))").param(admissionId.toString()).query(Object.class).single();
        Head h = head(admissionId);
        if (!"ADMITTED".equals(h.status())) return;
        RunningBill b = compute(h);
        var latest = jdbc.sql("SELECT seq, state FROM ipd_deposit_alert WHERE admission_id = ? ORDER BY seq DESC LIMIT 1").param(admissionId)
            .query((rs, n) -> new Object[]{rs.getInt(1), rs.getString(2)}).optional().orElse(null);
        boolean wasLow = latest != null && "LOW".equals(latest[1]);
        if (b.low() == wasLow || (!b.low() && latest == null)) return;
        int seq = latest == null ? 1 : (Integer) latest[0] + 1;
        UUID id = Ids.newId();
        long left = paise(b.left()), level = paise(b.lowLevel());
        int told = 0;
        if (b.low()) told = tellFamily(tenant, h, b, id);
        jdbc.sql("INSERT INTO ipd_deposit_alert (id, tenant_id, admission_id, seq, state, left_paise, level_paise, at, told) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)")
            .params(id, tenant, admissionId, seq, b.low() ? "LOW" : "OK", left, level, Timestamp.from(clock.instant()), told).update();
        audit.recordSystem(tenant, BedCharges.JOB, b.low() ? "ipd.deposit_low" : "ipd.deposit_ok", "admission", admissionId,
            Map.of("left", b.left(), "level", b.lowLevel(), "total", b.total(), "told", told));
    }

    /** The low-deposit message, to each phone with a live family link, or the patient's own phone when there is none. */
    private int tellFamily(UUID tenant, Head h, RunningBill b, UUID alertId) {
        Map<String, String> phones = new LinkedHashMap<>();   // phone → language
        jdbc.sql("SELECT phone, language FROM family_link WHERE admission_id = ? AND revoked_at IS NULL AND expires_at > ? ORDER BY created_at")
            .params(h.id(), Timestamp.from(clock.instant())).query((rs, n) -> phones.putIfAbsent(rs.getString(1), rs.getString(2))).list();
        if (phones.isEmpty())
            jdbc.sql("SELECT phone, preferred_language FROM patient WHERE id = ? AND phone IS NOT NULL").param(h.patientId())
                .query((rs, n) -> phones.putIfAbsent(rs.getString(1), rs.getString(2))).list();
        String hospital = jdbc.sql("SELECT name FROM tenant WHERE id = ?").param(tenant).query(String.class).optional().orElse("AmraCare");
        int n = 0;
        for (var e : phones.entrySet()) {
            if (IndianMobile.parse(e.getKey()).isEmpty()) continue;
            notifications.send(new NotificationRequest(tenant, h.patientId(), e.getKey(), Lang.of(langOrMr(e.getValue())), "ipd.low_deposit",
                Map.of("hospital", hospital, "ip", h.number(), "left", b.left(), "total", b.total()), "lowdep:" + alertId + ":" + e.getKey()));
            TenantScope.apply(jdbc, tenant);
            n++;
        }
        return n;
    }

    // ---------------------------------------------------------------- the family's link

    @Transactional
    public FamilyLink sendLink(CurrentUser user, UUID branch, UUID admissionId, NewFamilyLink in) {
        requireDesk(user, branch, true);
        TenantScope.apply(jdbc, user.tenantId());
        Head h = head(admissionId);
        if (!h.facility().equals(branch)) throw new UserError("admission-not-found", "That admission was not found.");
        if (!"ADMITTED".equals(h.status())) throw new UserError("admission-closed", "This patient has been discharged.");
        IndianMobile phone = IndianMobile.parse(in.phone()).orElseThrow(() -> new UserError("bad-phone", "The mobile number is not a valid Indian mobile number."));
        // the family's link only reaches them by WhatsApp or SMS: refuse rather than say "sent" when those are off
        if (messageSettings.fallback(user.tenantId()) == NotificationSettings.Fallback.NONE)
            throw new UserError("messages-off", "Messages to people without the app are switched off in Settings (Messages to patients), so the family would not get the link. Switch them on first.");
        TenantScope.apply(jdbc, user.tenantId());
        String code = newCode();
        UUID id = Ids.newId();
        Instant now = clock.instant();
        jdbc.sql("""
            INSERT INTO family_link (id, tenant_id, admission_id, phone, language, code_hash, created_at, created_by, created_name, expires_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
            .params(id, user.tenantId(), admissionId, phone.e164(), in.language(), sha256(code), Timestamp.from(now), user.userId(), StaffNames.of(user),
                Timestamp.from(now.plus(LINK_LIFE))).update();
        String hospital = jdbc.sql("SELECT name FROM tenant WHERE id = ?").param(user.tenantId()).query(String.class).optional().orElse("AmraCare");
        notifications.send(new NotificationRequest(user.tenantId(), h.patientId(), phone.e164(), Lang.of(in.language()), "ipd.family_bill",
            Map.of("hospital", hospital, "ip", h.number(), "link", publicUrl + "/api/f/" + code), "familybill:" + id));
        TenantScope.apply(jdbc, user.tenantId());
        audit.record("ipd.family_link_sent", "admission", admissionId, branch, Map.of("phone", phone.masked(), "language", in.language()));
        return links(admissionId).stream().filter(l -> l.id().equals(id)).findFirst().orElseThrow();
    }

    @Transactional(readOnly = true)
    public List<FamilyLink> links(CurrentUser user, UUID branch, UUID admissionId) {
        requireDesk(user, branch, true);
        TenantScope.apply(jdbc, user.tenantId());
        if (!head(admissionId).facility().equals(branch)) throw new UserError("admission-not-found", "That admission was not found.");
        return links(admissionId);
    }

    @Transactional
    public FamilyLink stopLink(CurrentUser user, UUID branch, UUID admissionId, UUID linkId) {
        requireDesk(user, branch, true);
        TenantScope.apply(jdbc, user.tenantId());
        if (!head(admissionId).facility().equals(branch)) throw new UserError("admission-not-found", "That admission was not found.");
        int n = jdbc.sql("UPDATE family_link SET revoked_at = ?, revoked_by = ? WHERE id = ? AND admission_id = ? AND revoked_at IS NULL")
            .params(Timestamp.from(clock.instant()), user.userId(), linkId, admissionId).update();
        if (n == 0 && links(admissionId).stream().noneMatch(l -> l.id().equals(linkId))) throw new UserError("link-not-found", "That link was not found.");
        audit.record("ipd.family_link_stopped", "admission", admissionId, branch, Map.of("link", linkId.toString()));
        return links(admissionId).stream().filter(l -> l.id().equals(linkId)).findFirst().orElseThrow();
    }

    private List<FamilyLink> links(UUID admissionId) {
        Instant now = clock.instant();
        return jdbc.sql("SELECT id, phone, language, created_at, created_name, expires_at, last_seen_at, revoked_at FROM family_link WHERE admission_id = ? ORDER BY created_at DESC")
            .param(admissionId).query((rs, n) -> {
                Instant expires = rs.getTimestamp(6).toInstant();
                Timestamp seen = rs.getTimestamp(7);
                return new FamilyLink(rs.getObject(1, UUID.class), new IndianMobile(rs.getString(2)).masked(), rs.getString(3), rs.getTimestamp(4).toInstant(),
                    rs.getString(5), expires, seen == null ? null : seen.toInstant(), rs.getTimestamp(8) == null && expires.isAfter(now));
            }).list();
    }

    /** The family page's figures for a code: empty for a wrong, stopped or expired link, or a stay that has ended. */
    record Family(RunningBill bill, String hospital, String initials, String language) {}

    @Transactional
    public Optional<Family> family(String code) {
        if (code == null || !code.matches("[A-Za-z0-9_-]{22}")) return Optional.empty();
        jdbc.sql("SELECT set_config('app.link_code', ?, true)").param(sha256(code)).query(String.class).single();
        var f = jdbc.sql("SELECT id, tenant_id, admission_id, language FROM family_link WHERE code_hash = current_setting('app.link_code') AND revoked_at IS NULL AND expires_at > ?")
            .param(Timestamp.from(clock.instant()))
            .query((rs, n) -> new Object[]{rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class), rs.getString(4)}).optional();
        jdbc.sql("SELECT set_config('app.link_code', '', true)").query(String.class).single();
        if (f.isEmpty()) return Optional.empty();
        UUID linkId = (UUID) f.get()[0], tenant = (UUID) f.get()[1], admission = (UUID) f.get()[2];
        TenantScope.apply(jdbc, tenant);
        Head h = head(admission);
        if (!"ADMITTED".equals(h.status())) return Optional.empty();
        jdbc.sql("UPDATE family_link SET last_seen_at = ? WHERE id = ? AND (last_seen_at IS NULL OR last_seen_at < ?)")
            .params(Timestamp.from(clock.instant()), linkId, Timestamp.from(clock.instant().minusSeconds(60))).update();
        String hospital = jdbc.sql("SELECT name FROM tenant WHERE id = ?").param(tenant).query(String.class).optional().orElse("AmraCare");
        return Optional.of(new Family(compute(h), hospital, initials(h.patientName()), (String) f.get()[3]));
    }

    // ---------------------------------------------------------------- helpers

    /** Reading: anyone at the desk or on the ward; links: the desk. */
    private static void requireDesk(CurrentUser user, UUID branch, boolean links) {
        for (Permission p : links ? List.of(Permission.PATIENT_REGISTER, Permission.BILL_CREATE, Permission.PAYMENT_COLLECT)
                                  : List.of(Permission.PATIENT_REGISTER, Permission.BILL_CREATE, Permission.PAYMENT_COLLECT, Permission.BED_MANAGE, Permission.PACKAGE_ABSORB))
            if (Access.can(user, p, branch)) return;
        Access.require(user, Permission.BILL_CREATE, branch);
    }

    /** "Sunanda Wankhede" → "S. W.": the family page never shows the name. */
    static String initials(String name) {
        StringBuilder b = new StringBuilder();
        for (String w : name.strip().split("\\s+")) if (!w.isEmpty()) { if (b.length() > 0) b.append(' '); b.appendCodePoint(w.codePointAt(0)).append('.'); }
        return b.toString();
    }

    static long paise(String rupees) { return new java.math.BigDecimal(rupees).movePointRight(2).longValueExact(); }
    private static String langOrMr(String l) { return l != null && List.of("en", "mr", "hi").contains(l) ? l : "mr"; }

    static String newCode() { byte[] b = new byte[16]; RANDOM.nextBytes(b); return Base64.getUrlEncoder().withoutPadding().encodeToString(b); }
    static String sha256(String s) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
