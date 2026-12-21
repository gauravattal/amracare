package in.amracare.onboarding;

import in.amracare.audit.AuditLog;
import in.amracare.notification.NotificationRequest;
import in.amracare.notification.Notifications;
import in.amracare.numbering.NumberSeries;
import in.amracare.onboarding.OnboardingDtos.*;
import in.amracare.shared.IndianMobile;
import in.amracare.shared.Lang;
import in.amracare.shared.UserError;
import in.amracare.staff.StaffMembers;
import in.amracare.tenancy.TenantScope;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.text.Normalizer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * DEV-020 (handbook 9ag): a clinic signs itself up, without AmraCare's help.
 * <ol>
 *   <li>{@link #start}: the hospital's name and kind, the city, the first branch, the owner's name, mobile and login
 *       name. The hospital is saved as PENDING under a fresh id (the signup's id), and a 6-digit code goes to the
 *       owner's mobile ({@code signup.code}, as login codes go: WhatsApp, then SMS). At most 3 signups per mobile a day.</li>
 *   <li>{@link #finish}: the code (5 tries, 15 minutes) and the owner's password. Then the first branch with its
 *       patient-number series, the owner's login (Keycloak) and staff record are made, the hospital becomes ACTIVE,
 *       and a welcome message tells the owner their login name.</li>
 * </ol>
 * Everything a hospital needs next is on the setup checklist ({@link Setup}).
 */
@Service
public class Signup {
    static final int PER_DAY = 3, TRIES = 5;
    static final Duration VALID = Duration.ofMinutes(15);
    private static final SecureRandom RANDOM = new SecureRandom();
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final Notifications notifications;
    private final NumberSeries numbers;
    private final StaffMembers staff;
    private final AuditLog audit;
    private final Clock clock;
    private final String publicUrl;

    Signup(JdbcClient jdbc, TransactionTemplate tx, Notifications notifications, NumberSeries numbers, StaffMembers staff, AuditLog audit,
           Clock clock, @Value("${amracare.links.public-url:http://localhost:5173}") String publicUrl) {
        this.jdbc = jdbc; this.tx = tx; this.notifications = notifications; this.numbers = numbers; this.staff = staff; this.audit = audit;
        this.clock = clock; this.publicUrl = publicUrl.replaceAll("/$", "");
    }

    // ---------------------------------------------------------------- names

    /** A hospital code from its name: "Shree Sai Clinic, Amravati" → "shreesaiclinic" (at most 14, starts with a letter). */
    static String codeFrom(String name) {
        String ascii = Normalizer.normalize(name, Normalizer.Form.NFKD).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
        ascii = ascii.replaceFirst("^[0-9]+", "");
        if (ascii.length() > 14) ascii = ascii.substring(0, 14);
        return ascii.length() >= 3 ? ascii : "clinic" + ascii;
    }
    static String checkCode(String code) {
        if (code == null || !code.matches("[a-z][a-z0-9]{2,19}"))
            throw new UserError("bad-code", "The short name is 3 to 20 small letters or digits, starting with a letter, like saiclinic.");
        return code;
    }
    static String checkLogin(String login) {
        String l = login == null ? "" : login.strip().toLowerCase(Locale.ROOT);
        if (!l.matches("[a-z][a-z0-9._-]{1,30}"))
            throw new UserError("bad-login-name", "A login name is 2 to 31 small letters, digits, dots or dashes, starting with a letter, like omkar.");
        return l;
    }
    /** Patient-number prefixes from the code: saiclinic → SAI1 and TSA1. */
    static String[] prefixes(String code) {
        String letters = code.replaceAll("[^a-z]", "").toUpperCase(Locale.ROOT);
        String three = (letters + "XXX").substring(0, 3), two = three.substring(0, 2);
        return new String[]{three + "1", "T" + two + "1"};
    }

    // ---------------------------------------------------------------- step 1

    public SignupStarted start(StartSignup in) {
        String phone = IndianMobile.parse(in.ownerPhone()).map(IndianMobile::e164)
            .orElseThrow(() -> new UserError("bad-phone", "Enter a 10-digit Indian mobile number."));
        String code = checkCode(in.code() == null || in.code().isBlank() ? codeFrom(in.hospitalName()) : in.code().strip().toLowerCase(Locale.ROOT));
        String username = code + "." + checkLogin(in.loginName());
        UUID id = UUID.randomUUID();
        String otp = String.format("%06d", RANDOM.nextInt(1_000_000));
        Instant now = clock.instant(), until = now.plus(VALID);
        try {
            tx.executeWithoutResult(s -> {
                jdbc.sql("SELECT set_config('app.signup_phone', ?, true)").param(phone).query(String.class).single();
                long recent = jdbc.sql("SELECT count(*) FROM signup_limit WHERE at > ?").param(Timestamp.from(now.minus(Duration.ofDays(1)))).query(Long.class).single();
                if (recent >= PER_DAY) throw new UserError("signup-limit", "This mobile has started 3 signups today. Try again tomorrow, or call AmraCare.");
                jdbc.sql("INSERT INTO signup_limit (phone, at) VALUES (?, ?)").params(phone, Timestamp.from(now)).update();
                TenantScope.apply(jdbc, id);
                jdbc.sql("INSERT INTO tenant (id, name, city, code, status, kind, created_at) VALUES (?, ?, ?, ?, 'PENDING', ?, ?)")
                    .params(id, in.hospitalName().strip(), in.city().strip(), code, in.kind().name(), Timestamp.from(now)).update();
                jdbc.sql("""
                        INSERT INTO tenant_signup (tenant_id, hospital_name, kind, city, branch_name, owner_name, owner_phone, username, code_hash, created_at, expires_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                    .params(id, in.hospitalName().strip(), in.kind().name(), in.city().strip(), in.branchName().strip(), in.ownerName().strip(), phone,
                        username, sha256(otp), Timestamp.from(now), Timestamp.from(until)).update();
                notifications.send(new NotificationRequest(id, null, phone, Lang.of(in.lang().name()), "signup.code", Map.of("code", otp), "signup-code:" + id));
            });
        } catch (DuplicateKeyException e) {
            throw new UserError("code-taken", "Another hospital already uses the short name " + code + ". Choose another, like " + code + "2.");
        }
        return new SignupStarted(id, username, phone.substring(phone.length() - 4), until);
    }

    // ---------------------------------------------------------------- step 2

    private record Pending(String hospital, String kind, String city, String branch, String owner, String phone, String username,
                           String codeHash, int attempts, Instant expires, boolean finished) {}

    public SignupFinished finish(UUID id, FinishSignup in) {
        // first check the code in a transaction of its own, so a wrong try is counted even though it is refused
        String wrong = tx.execute(s -> {
            Pending p = pending(id);
            if (p.finished()) return "signup-done";
            if (!clock.instant().isBefore(p.expires())) return "signup-expired";
            if (p.attempts() >= TRIES) return "signup-locked";
            if (!MessageDigest.isEqual(p.codeHash().getBytes(StandardCharsets.US_ASCII), sha256(in.code().strip()).getBytes(StandardCharsets.US_ASCII))) {
                jdbc.sql("UPDATE tenant_signup SET attempts = attempts + 1 WHERE tenant_id = ?").param(id).update();
                return p.attempts() + 1 >= TRIES ? "signup-locked" : "signup-code-wrong";
            }
            return null;
        });
        if (wrong != null) throw switch (wrong) {
            case "signup-done" -> new UserError(wrong, "This hospital is set up already. Sign in.");
            case "signup-expired" -> new UserError(wrong, "The code has expired. Start again.");
            case "signup-locked" -> new UserError(wrong, "Too many wrong codes. Start again.");
            default -> new UserError(wrong, "That code is not right. Check the message and try again.");
        };
        return tx.execute(s -> {
            Pending p = pending(id);                                          // locked again: a double click finishes once
            if (p.finished()) throw new UserError("signup-done", "This hospital is set up already. Sign in.");
            if (in.password().length() < 10 || in.password().equalsIgnoreCase(p.username()))
                throw new UserError("weak-password", "Use at least 10 characters, not the login name.");
            Instant now = clock.instant();
            UUID branch = UUID.randomUUID();
            jdbc.sql("INSERT INTO facility (id, tenant_id, name, created_at) VALUES (?, ?, ?, ?)").params(branch, id, p.branch(), Timestamp.from(now)).update();
            String code = p.username().substring(0, p.username().indexOf('.'));
            String[] prefix = prefixes(code);
            numbers.configure(id, branch, "mrn", prefix[0]);
            numbers.configure(id, branch, "mrn-temp", prefix[1]);
            String userId = staff.createOwner(id, p.username(), p.owner(), p.phone(), branch, in.password());   // Keycloak last
            jdbc.sql("UPDATE tenant SET status = 'ACTIVE', phone = ? WHERE id = ?").params(p.phone(), id).update();
            jdbc.sql("UPDATE tenant_signup SET finished_at = ?, user_id = ? WHERE tenant_id = ?").params(Timestamp.from(now), userId, id).update();
            audit.recordSystem(id, "signup", "tenant.signed_up", "tenant", id, Map.of("owner", p.username(), "branch", branch.toString(), "kind", p.kind()));
            notifications.send(new NotificationRequest(id, null, p.phone(), Lang.EN, "signup.welcome",
                Map.of("hospital", p.hospital(), "username", p.username(), "link", publicUrl), "signup-welcome:" + id));
            return new SignupFinished(p.username(), p.hospital(), publicUrl);
        });
    }

    private Pending pending(UUID id) {
        TenantScope.apply(jdbc, id);
        return jdbc.sql("SELECT * FROM tenant_signup WHERE tenant_id = ? FOR UPDATE").param(id).query((rs, n) -> new Pending(
                rs.getString("hospital_name"), rs.getString("kind"), rs.getString("city"), rs.getString("branch_name"), rs.getString("owner_name"),
                rs.getString("owner_phone"), rs.getString("username"), rs.getString("code_hash"), rs.getInt("attempts"),
                rs.getTimestamp("expires_at").toInstant(), rs.getTimestamp("finished_at") != null))
            .optional().orElseThrow(() -> new UserError("signup-not-found", "No such signup. Start again."));
    }

    static String sha256(String s) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
