package in.amracare.devices;

import in.amracare.audit.AuditLog;
import in.amracare.devices.DeviceDtos.*;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.identity.StaffNames;
import in.amracare.shared.Ids;
import in.amracare.shared.Refused;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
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
 * DEV-046 devices (handbook 9z). An admin or owner (DEVICE_MANAGE) gives a one-time code (10 minutes); typed on a
 * signed-in staff browser it registers that device and returns a credential (device id + secret) that the device keeps
 * and sends as the X-Device header. Only SHA-256 hashes of codes and secrets are stored. Revoking a device refuses its
 * very next request (403 device-revoked; the done-when asks for within a minute) and its next check-in
 * (GET /api/devices/me, every 30 seconds) tells it to wipe what it keeps; it reports when it has. A hospital can also
 * require registered devices: then staff requests without a valid device are refused (device-not-registered), except
 * the calls needed to register.
 */
@Service
public class Devices {
    public static final String HEADER = "X-Device";
    static final Duration CODE_LIFE = Duration.ofMinutes(10);
    private static final String ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";   // no 0/O, 1/I/L
    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final Clock clock;

    Devices(JdbcClient jdbc, AuditLog audit, Clock clock) { this.jdbc = jdbc; this.audit = audit; this.clock = clock; }

    // ---------------------------------------------------------------- every staff request

    /** Called for each staff API request (DeviceCheck). Refuses revoked or unknown devices, and devices left out when required. */
    @Transactional
    public void check(CurrentUser user, String header) {
        TenantScope.apply(jdbc, user.tenantId());
        if (header == null || header.isBlank()) {
            if (required(user.tenantId()))
                throw new Refused("device-not-registered", "This hospital lets staff use AmraCare only on registered devices. Ask the admin for a device code.");
            return;
        }
        var d = find(header).orElseThrow(() -> new Refused("device-unknown", "This device is not registered with this hospital."));
        if (d.status().equals("REVOKED")) throw new Refused("device-revoked", "This device was removed by the hospital. Its AmraCare data will be wiped.");
        Instant now = clock.instant();
        jdbc.sql("UPDATE device SET last_seen_at = ?, last_seen_name = ? WHERE id = ? AND (last_seen_at IS NULL OR last_seen_at < ?)")
            .params(Timestamp.from(now), StaffNames.of(user), d.id(), Timestamp.from(now.minusSeconds(60))).update();
    }

    // ---------------------------------------------------------------- this device

    @Transactional
    public ThisDevice me(CurrentUser user, String header) {
        TenantScope.apply(jdbc, user.tenantId());
        boolean required = required(user.tenantId());
        if (header == null || header.isBlank()) return new ThisDevice(State.NONE, null, null, required, false, null, null);
        var d = find(header).orElse(null);
        if (d == null) return new ThisDevice(State.UNKNOWN, null, null, required, false, null, null);
        boolean revoked = d.status().equals("REVOKED");
        return new ThisDevice(revoked ? State.REVOKED : State.ACTIVE, d.id(), d.name(), required, revoked, revoked ? null : code(d.number()), revoked ? null : d.facility());
    }

    /** The device wiped its data after being revoked. */
    @Transactional
    public ThisDevice wiped(CurrentUser user, String header) {
        TenantScope.apply(jdbc, user.tenantId());
        var d = find(header == null ? "" : header).orElseThrow(() -> new Refused("device-unknown", "This device is not registered with this hospital."));
        if (!d.status().equals("REVOKED")) throw new UserError("device-active", "Only a removed device is wiped.");
        int n = jdbc.sql("UPDATE device SET wiped_at = ? WHERE id = ? AND wiped_at IS NULL").params(Timestamp.from(clock.instant()), d.id()).update();
        if (n > 0) audit.record("device.wiped", "device", d.id(), d.facility(), Map.of("name", d.name()));
        return new ThisDevice(State.REVOKED, d.id(), d.name(), required(user.tenantId()), false, null, null);
    }

    @Transactional
    public Registered register(CurrentUser user, Register in) {
        TenantScope.apply(jdbc, user.tenantId());
        String code = in.code().toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
        record C(String hash, UUID facility, String name, String kind, Timestamp expires, Timestamp used) {}
        var c = jdbc.sql("SELECT code_hash, facility_id, name, kind, expires_at, used_at FROM device_code WHERE code_hash = ? FOR UPDATE").param(sha256(code))
            .query((rs, n) -> new C(rs.getString(1), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4), rs.getTimestamp(5), rs.getTimestamp(6))).optional()
            .orElseThrow(() -> new UserError("device-code-wrong", "That code is not right. Ask the admin for a new one."));
        if (c.used() != null) throw new UserError("device-code-used", "That code has been used. Ask the admin for a new one.");
        if (c.expires().toInstant().isBefore(clock.instant())) throw new UserError("device-code-expired", "That code has expired. Ask the admin for a new one.");
        if (!user.facilityIds().contains(c.facility())) throw new UserError("device-code-other-branch", "That code is for a branch you do not work at.");
        UUID id = Ids.newId();
        String secret = randomSecret();
        Timestamp now = Timestamp.from(clock.instant());
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(?, 4))").param("device-number:" + user.tenantId()).query((rs, n) -> 1).list();
        int number = jdbc.sql("SELECT coalesce(max(number), 0) + 1 FROM device").query(Integer.class).single();
        if (number > 1295) throw new UserError("devices-full", "This hospital has registered 1,295 devices; no more numbers are left.");
        jdbc.sql("""
            INSERT INTO device (id, tenant_id, facility_id, name, kind, secret_hash, status, user_agent, registered_at, registered_by, registered_name, number)
            VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE', ?, ?, ?, ?, ?)""")
            .params(id, user.tenantId(), c.facility(), c.name(), c.kind(), sha256(secret), trim(in.userAgent(), 300), now, user.userId(), StaffNames.of(user), number).update();
        jdbc.sql("UPDATE device_code SET used_at = ?, device_id = ? WHERE code_hash = ?").params(now, id, c.hash()).update();
        audit.record("device.registered", "device", id, c.facility(), Map.of("name", c.name(), "kind", c.kind()));
        return new Registered(id, id + "." + secret, c.name(), Kind.valueOf(c.kind()), c.facility(), code(number));
    }

    // ---------------------------------------------------------------- managing

    @Transactional
    public NewCode createCode(CurrentUser user, UUID branch, CodeRequest in) {
        Access.require(user, Permission.DEVICE_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 8; i++) sb.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        String code = sb.toString();
        Instant now = clock.instant(), expires = now.plus(CODE_LIFE);
        jdbc.sql("""
            INSERT INTO device_code (code_hash, tenant_id, facility_id, name, kind, created_at, created_by, expires_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)""")
            .params(sha256(code), user.tenantId(), branch, in.name().strip(), in.kind().name(), Timestamp.from(now), user.userId(), Timestamp.from(expires)).update();
        audit.record("device.code_created", "facility", branch, branch, Map.of("name", in.name().strip()));
        return new NewCode(code.substring(0, 4) + "-" + code.substring(4), expires, in.name().strip(), in.kind());
    }

    @Transactional
    public List<Device> list(CurrentUser user, UUID branch) {
        Access.require(user, Permission.DEVICE_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return jdbc.sql("SELECT * FROM device ORDER BY status, registered_at DESC").query((rs, n) -> new Device(rs.getObject("id", UUID.class),
            rs.getObject("facility_id", UUID.class), rs.getString("name"), Kind.valueOf(rs.getString("kind")), State.valueOf(rs.getString("status")),
            rs.getTimestamp("registered_at").toInstant(), rs.getString("registered_name"), ts(rs.getTimestamp("last_seen_at")), rs.getString("last_seen_name"),
            ts(rs.getTimestamp("revoked_at")), rs.getString("revoked_name"), rs.getString("revoke_reason"), ts(rs.getTimestamp("wiped_at")), rs.getString("user_agent"))).list();
    }

    /** Takes effect on the device's very next request; its next check-in (within 30 seconds) wipes it. */
    @Transactional
    public Device revoke(CurrentUser user, UUID branch, UUID id, Revoke in) {
        Access.require(user, Permission.DEVICE_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        int n = jdbc.sql("UPDATE device SET status = 'REVOKED', revoked_at = ?, revoked_by = ?, revoked_name = ?, revoke_reason = ? WHERE id = ? AND status = 'ACTIVE'")
            .params(Timestamp.from(clock.instant()), user.userId(), StaffNames.of(user), in.reason().strip(), id).update();
        if (n == 0) throw new UserError("device-not-active", "That device is not registered or was already removed.");
        audit.record("device.revoked", "device", id, branch, Map.of("reason", in.reason().strip()));
        return list(user, branch).stream().filter(d -> d.id().equals(id)).findFirst().orElseThrow();
    }

    @Transactional
    public DeviceSettings settings(CurrentUser user, UUID branch) {
        Access.require(user, Permission.DEVICE_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return new DeviceSettings(required(user.tenantId()));
    }

    @Transactional
    public DeviceSettings saveSettings(CurrentUser user, UUID branch, DeviceSettings in) {
        Access.require(user, Permission.DEVICE_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        jdbc.sql("""
            INSERT INTO device_setting (tenant_id, required, updated_at, updated_by) VALUES (?, ?, ?, ?)
            ON CONFLICT (tenant_id) DO UPDATE SET required = EXCLUDED.required, updated_at = EXCLUDED.updated_at, updated_by = EXCLUDED.updated_by""")
            .params(user.tenantId(), in.required(), Timestamp.from(clock.instant()), user.userId()).update();
        audit.record("device.setting_changed", "facility", branch, branch, Map.of("required", in.required()));
        return new DeviceSettings(in.required());
    }

    // ---------------------------------------------------------------- helpers

    record Row(UUID id, UUID facility, String name, String status, String hash, int number, long lastSeq) {}

    /** DEV-043: a registered, active device as the sync API needs it. */
    public record DeviceRef(UUID id, UUID facilityId, String name, String code, long lastSeq) {}

    /** DEV-043: the active device named by the credential, its row locked so its commands are applied one after another. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public DeviceRef lockActive(CurrentUser user, String header) {
        TenantScope.apply(jdbc, user.tenantId());
        var d = find(header == null ? "" : header).orElseThrow(() -> new Refused("device-unknown", "Only a registered device can send offline work."));
        if (d.status().equals("REVOKED")) throw new Refused("device-revoked", "This device was removed by the hospital. Its AmraCare data will be wiped.");
        long seq = jdbc.sql("SELECT last_seq FROM device WHERE id = ? FOR UPDATE").param(d.id()).query(Long.class).single();
        return new DeviceRef(d.id(), d.facility(), d.name(), code(d.number()), seq);
    }

    /** DEV-043: the device's commands up to seq have been dealt with. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void advance(UUID deviceId, long seq) {
        jdbc.sql("UPDATE device SET last_seq = ? WHERE id = ? AND last_seq < ?").params(seq, deviceId, seq).update();
    }

    /** Device number 7 → "07", 36 → "10": two base-36 characters for its series names and prefixes. */
    public static String code(int number) {
        String c = Integer.toString(number, 36).toUpperCase(Locale.ROOT);
        return c.length() == 1 ? "0" + c : c;
    }

    /** The device named by a credential "id.secret", if this hospital has it and the secret matches. */
    private Optional<Row> find(String header) {
        int dot = header.indexOf('.');
        if (dot < 1) return Optional.empty();
        UUID id;
        try { id = UUID.fromString(header.substring(0, dot).strip()); } catch (IllegalArgumentException e) { return Optional.empty(); }
        String hash = sha256(header.substring(dot + 1).strip());
        return jdbc.sql("SELECT id, facility_id, name, status, secret_hash, number, last_seq FROM device WHERE id = ?").param(id)
            .query((rs, n) -> new Row(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4), rs.getString(5),
                rs.getInt(6), rs.getLong(7))).optional()
            .filter(r -> MessageDigest.isEqual(r.hash().getBytes(StandardCharsets.US_ASCII), hash.getBytes(StandardCharsets.US_ASCII)));
    }

    private boolean required(UUID tenant) {
        return jdbc.sql("SELECT required FROM device_setting WHERE tenant_id = ?").param(tenant).query(Boolean.class).optional().orElse(false);
    }

    private static String randomSecret() {
        byte[] b = new byte[32];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    private static String trim(String s, int max) { return s == null ? null : s.length() > max ? s.substring(0, max) : s; }
    private static Instant ts(Timestamp t) { return t == null ? null : t.toInstant(); }
}
