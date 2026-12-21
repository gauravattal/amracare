package in.amracare.opd;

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
import in.amracare.shared.IstClock;
import in.amracare.shared.Lang;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;

/**
 * DEV-047 (handbook 9ad): what the public patient pages show and do, for nobody signed in. Every method starts from a
 * link code (TokenLinks, BookingLinks), which finds the hospital; nothing is read from the request but the code and
 * the form. Bookings are confirmed by a 6-digit code sent to the mobile number, and are audited as
 * "system:web-booking".
 */
@Service
class PatientWeb {
    static final int DAYS_AHEAD = 7;
    static final int CODE_MINUTES = 10;
    static final int MAX_TRIES = 5;
    static final int CODES_PER_PHONE_PER_HOUR = 3;
    static final int CODES_PER_LINK_PER_10_MIN = 30;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final TokenLinks tokenLinks;
    private final BookingLinks bookingLinks;
    private final Schedules schedules;
    private final Appointments appointments;
    private final TokenQueue queue;
    private final PatientRegistry patients;
    private final Notifications notifications;
    private final AuditLog audit;
    private final Clock clock;

    PatientWeb(JdbcClient jdbc, PlatformTransactionManager txm, TokenLinks tokenLinks, BookingLinks bookingLinks, Schedules schedules,
               Appointments appointments, TokenQueue queue, PatientRegistry patients, Notifications notifications, AuditLog audit, Clock clock) {
        this.jdbc = jdbc; this.tx = new TransactionTemplate(txm); this.tokenLinks = tokenLinks; this.bookingLinks = bookingLinks;
        this.schedules = schedules; this.appointments = appointments; this.queue = queue; this.patients = patients;
        this.notifications = notifications; this.audit = audit; this.clock = clock;
    }

    private LocalDateTime now() { return new IstClock(clock).now(); }
    private String hospital(UUID tenant) {
        TenantScope.apply(jdbc, tenant);
        return jdbc.sql("SELECT name FROM tenant WHERE id = ?").param(tenant).query(String.class).optional().orElse("AmraCare");
    }

    // ================================================================ live token status

    record TokenStatus(String lang, String hospital, String branch, String doctor, String specialty, String room, LocalDate date,
                       LocalDateTime start, LocalDateTime end, int number, QueueDtos.TokenStatus state, Integer nowServing,
                       Integer ahead, Integer lateMinutes, String movedToDoctor, Integer movedToNumber, LocalDateTime updated, boolean live) {}

    Optional<TokenStatus> token(String code) {
        return tx.execute(st -> {
            var f = tokenLinks.open(code).orElse(null);
            if (f == null) return Optional.<TokenStatus>empty();
            var tok = queue.token(f.tenantId(), f.tokenId()).orElse(null);
            String key = queue.sessionKeyOfToken(f.tenantId(), f.tokenId()).orElse(null);
            var s = key == null ? null : schedules.sessionByKey(f.tenantId(), key).orElse(null);
            if (tok == null || s == null) return Optional.<TokenStatus>empty();
            LocalDateTime now = now();
            var lineup = queue.lineup(f.tenantId(), key).orElse(null);
            Integer serving = null, ahead = null;
            if (lineup != null) for (var t : lineup.tokens()) {
                if (t.status() == QueueDtos.TokenStatus.CALLED) serving = t.number();
                if (t.id().equals(tok.id())) ahead = t.ahead();
            }
            var line = queue.boardLine(f.tenantId(), s, now);
            TenantScope.apply(jdbc, f.tenantId());
            String lang = jdbc.sql("SELECT preferred_language FROM patient WHERE id = ?").param(tok.patientId()).query(String.class).optional().orElse("mr");
            var moved = jdbc.sql("""
                    SELECT n.number, d.full_name FROM queue_token t JOIN queue_token n ON n.id = t.moved_to_token JOIN doctor d ON d.id = n.doctor_id
                    WHERE t.id = ?""").param(tok.id())
                .query((rs, i) -> new Object[]{rs.getInt(1), rs.getString(2)}).optional().orElse(null);
            var state = tok.status();
            boolean live = (state == QueueDtos.TokenStatus.WAITING || state == QueueDtos.TokenStatus.CALLED || state == QueueDtos.TokenStatus.SKIPPED)
                && now.isBefore(s.end().plusHours(2));
            return Optional.of(new TokenStatus(lang, hospital(f.tenantId()), s.facilityName(), s.doctorName(), s.specialty(), s.room(), s.date(),
                s.start(), s.end(), tok.number(), state, serving, ahead, line == null ? null : line.lateMinutes(),
                moved == null ? (line == null ? null : line.movedToDoctor()) : (String) moved[1], moved == null ? null : (Integer) moved[0], now, live));
        });
    }

    // ================================================================ booking

    record SessionRow(String key, String doctor, String specialty, LocalDate date, LocalDateTime start, LocalDateTime end, int free) {}
    record Home(String hospital, String branch, List<SessionRow> sessions) {}
    record Slots(String hospital, String branch, SessionRow session, List<LocalDateTime> free) {}

    private List<ScheduleDtos.Session> open(BookingLinks.Found f) {
        LocalDateTime now = now();
        return schedules.sessionsInScope(f.tenantId(), Set.of(f.facilityId()), null, now.toLocalDate(), DAYS_AHEAD).stream()
            .filter(s -> s.status() == SessionCalendar.Status.OPEN && s.end().isAfter(now))
            .sorted(Comparator.comparing(ScheduleDtos.Session::start).thenComparing(ScheduleDtos.Session::doctorName)).toList();
    }

    private SessionRow row(UUID tenant, ScheduleDtos.Session s) {
        return new SessionRow(s.key(), s.doctorName(), s.specialty(), s.date(), s.start(), s.end(), appointments.freeSlots(tenant, s).size());
    }

    Optional<Home> home(String code) {
        return tx.execute(st -> {
            var f = bookingLinks.open(code).orElse(null);
            if (f == null) return Optional.<Home>empty();
            String branch = branchName(f);
            List<SessionRow> rows = open(f).stream().map(s -> row(f.tenantId(), s)).toList();
            return Optional.of(new Home(hospital(f.tenantId()), branch, rows));
        });
    }

    Optional<Slots> slots(String code, String sessionKey) {
        return tx.execute(st -> {
            var f = bookingLinks.open(code).orElse(null);
            if (f == null) return Optional.<Slots>empty();
            var s = open(f).stream().filter(x -> x.key().equals(sessionKey)).findFirst().orElse(null);
            if (s == null) return Optional.<Slots>empty();
            return Optional.of(new Slots(hospital(f.tenantId()), branchName(f), row(f.tenantId(), s), appointments.freeSlots(f.tenantId(), s)));
        });
    }

    private String branchName(BookingLinks.Found f) {
        TenantScope.apply(jdbc, f.tenantId());
        return jdbc.sql("SELECT name FROM facility WHERE id = ?").param(f.facilityId()).query(String.class).single();
    }

    record Form(String session, String slot, String name, String phone, String age, String sex, String lang) {}
    /** A form answer: the booking waiting for its code, or the problem to show with the form again. */
    record Started(UUID bookingId, String maskedPhone, String error) {}

    Optional<Started> start(String code, Form in) {
        return tx.execute(st -> {
            var f = bookingLinks.open(code).orElse(null);
            if (f == null) return Optional.<Started>empty();
            var s = open(f).stream().filter(x -> x.key().equals(in.session())).findFirst().orElse(null);
            if (s == null) return Optional.<Started>empty();
            String name = in.name() == null ? "" : in.name().strip().replaceAll("\\s+", " ");
            var phone = IndianMobile.parse(in.phone() == null ? "" : in.phone());
            Integer age = parseInt(in.age());
            Sex sex = switch (in.sex() == null ? "" : in.sex()) { case "MALE" -> Sex.MALE; case "FEMALE" -> Sex.FEMALE; case "OTHER" -> Sex.OTHER; default -> null; };
            LocalDateTime slot;
            try { slot = LocalDateTime.parse(in.slot()); } catch (RuntimeException e) { slot = null; }
            if (name.length() < 2 || name.length() > 100 || !name.matches("[\\p{L}\\p{M} .'-]+")) return Optional.of(new Started(null, null, "name"));
            if (phone.isEmpty()) return Optional.of(new Started(null, null, "phone"));
            if (age == null || age < 0 || age > 120) return Optional.of(new Started(null, null, "age"));
            if (sex == null) return Optional.of(new Started(null, null, "sex"));
            if (slot == null || !appointments.freeSlots(f.tenantId(), s).contains(slot)) return Optional.of(new Started(null, null, "slot-taken"));
            TenantScope.apply(jdbc, f.tenantId());
            Timestamp hourAgo = Timestamp.from(clock.instant().minus(Duration.ofHours(1)));
            if (jdbc.sql("SELECT count(*) FROM web_booking WHERE phone = ? AND created_at > ?").params(phone.get().e164(), hourAgo).query(Long.class).single()
                    >= CODES_PER_PHONE_PER_HOUR) return Optional.of(new Started(null, null, "too-many-codes"));
            if (jdbc.sql("SELECT count(*) FROM web_booking WHERE link_id = ? AND created_at > ?")
                    .params(f.linkId(), Timestamp.from(clock.instant().minus(Duration.ofMinutes(10)))).query(Long.class).single()
                    >= CODES_PER_LINK_PER_10_MIN) return Optional.of(new Started(null, null, "busy"));
            String lang = WebPages.lang(in.lang(), "mr");
            UUID id = UUID.randomUUID();
            String otp = String.format("%06d", RANDOM.nextInt(1_000_000));
            Instant at = clock.instant();
            jdbc.sql("""
                    INSERT INTO web_booking (id, tenant_id, facility_id, link_id, session_key, slot_start, full_name, phone, age_years, sex, lang,
                                             code_hash, created_at, expires_at, status)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'PENDING')""")
                .params(id, f.tenantId(), f.facilityId(), f.linkId(), s.key(), slot, name, phone.get().e164(), age, sex.name(), lang,
                    TokenLinks.sha256(id + ":" + otp), Timestamp.from(at), Timestamp.from(at.plus(Duration.ofMinutes(CODE_MINUTES)))).update();
            notifications.send(new NotificationRequest(f.tenantId(), null, phone.get().e164(), Lang.of(lang), "booking.code",
                Map.of("code", otp, "hospital", hospital(f.tenantId())), "booking-code:" + id));
            String e = phone.get().e164();
            return Optional.of(new Started(id, "+91 •••••• " + e.substring(e.length() - 4), null));
        });
    }

    record Booked(String hospital, String branch, String doctor, String specialty, LocalDateTime slot, String patientName) {}
    /** The outcome of entering the code: booked, or the problem (wrong-code, expired, too-many-tries, slot-taken, already-booked). */
    record Confirmed(Booked booked, String error, String maskedPhone) {}

    private record Pending(UUID id, UUID tenant, UUID facility, String sessionKey, LocalDateTime slot, String name, String phone, int age,
                           String sex, String lang, String hash, int attempts, Instant expires, String status) {}

    Optional<Confirmed> confirm(String code, String bookingId, String otp) {
        UUID id;
        try { id = UUID.fromString(bookingId); } catch (RuntimeException e) { return Optional.empty(); }
        final String[] failure = {null};
        Optional<Confirmed> out;
        try {
            out = tx.execute(st -> {
                var f = bookingLinks.open(code).orElse(null);
                if (f == null) return Optional.<Confirmed>empty();
                TenantScope.apply(jdbc, f.tenantId());
                var p = jdbc.sql("SELECT * FROM web_booking WHERE id = ? AND link_id = ? FOR UPDATE").params(id, f.linkId())
                    .query((rs, n) -> new Pending(rs.getObject("id", UUID.class), rs.getObject("tenant_id", UUID.class), rs.getObject("facility_id", UUID.class),
                        rs.getString("session_key"), rs.getObject("slot_start", LocalDateTime.class), rs.getString("full_name"), rs.getString("phone"),
                        rs.getInt("age_years"), rs.getString("sex"), rs.getString("lang"), rs.getString("code_hash"), rs.getInt("attempts"),
                        rs.getTimestamp("expires_at").toInstant(), rs.getString("status"))).optional().orElse(null);
                if (p == null) return Optional.<Confirmed>empty();
                String masked = "+91 •••••• " + p.phone().substring(p.phone().length() - 4);
                if (!"PENDING".equals(p.status())) return Optional.of(new Confirmed(null, "used", masked));
                if (!clock.instant().isBefore(p.expires())) { finish(p.id(), "FAILED"); return Optional.of(new Confirmed(null, "expired", masked)); }
                String given = otp == null ? "" : otp.replaceAll("\\D", "");
                if (!java.security.MessageDigest.isEqual(TokenLinks.sha256(p.id() + ":" + given).getBytes(), p.hash().getBytes())) {
                    int tries = p.attempts() + 1;
                    jdbc.sql("UPDATE web_booking SET attempts = ? WHERE id = ?").params(tries, p.id()).update();
                    if (tries >= MAX_TRIES) { finish(p.id(), "FAILED"); return Optional.of(new Confirmed(null, "too-many-tries", masked)); }
                    return Optional.of(new Confirmed(null, "wrong-code", masked));
                }
                var s = schedules.sessionByKey(p.tenant(), p.sessionKey()).orElse(null);
                if (s == null) { failure[0] = "slot-taken"; throw new UserError("slot-taken", "The session is gone."); }
                return audit.asSystem(p.tenant(), "web-booking", () -> {
                    UUID patient = findOrRegister(p);
                    UUID appt;
                    try { appt = appointments.bookFromWeb(p.tenant(), s, p.slot(), patient); }
                    catch (UserError e) { failure[0] = e.code(); throw e; }
                    TenantScope.apply(jdbc, p.tenant());
                    jdbc.sql("UPDATE web_booking SET status = 'BOOKED', appointment_id = ?, patient_id = ?, finished_at = ? WHERE id = ?")
                        .params(appt, patient, Timestamp.from(clock.instant()), p.id()).update();
                    return Optional.of(new Confirmed(new Booked(hospital(p.tenant()), s.facilityName(), s.doctorName(), s.specialty(), p.slot(), p.name()), null, masked));
                });
            });
        } catch (UserError e) {
            // the booking itself was refused (someone took the slot meanwhile): nothing was registered; the code is used up
            String why = failure[0] != null ? failure[0] : e.code();
            tx.executeWithoutResult(st -> {
                bookingLinks.open(code).ifPresent(f -> { TenantScope.apply(jdbc, f.tenantId()); finish(id, "FAILED"); });
            });
            return Optional.of(new Confirmed(null, why, null));
        }
        return out;
    }

    private void finish(UUID id, String status) {
        jdbc.sql("UPDATE web_booking SET status = ?, finished_at = ? WHERE id = ? AND status = 'PENDING'")
            .params(status, Timestamp.from(clock.instant()), id).update();
    }

    /**
     * The patient: an existing record with this mobile number and the same name (letters and spaces, any case) is used;
     * otherwise a new one is registered at the branch. Reception sees possible duplicates as usual (9f).
     */
    private UUID findOrRegister(Pending p) {
        TenantScope.apply(jdbc, p.tenant());
        String wanted = normal(p.name());
        for (var r : jdbc.sql("SELECT id, full_name FROM patient WHERE phone = ? AND merged_into IS NULL AND restricted_at IS NULL ORDER BY created_at")
                .param(p.phone()).query((rs, n) -> new Object[]{rs.getObject(1, UUID.class), rs.getString(2)}).list())
            if (normal((String) r[1]).equals(wanted)) return (UUID) r[0];
        var system = new CurrentUser("system:web-booking", p.tenant(), Set.of(p.facility()), Set.of());
        var np = new NewPatient(p.name(), Sex.valueOf(p.sex()), null, p.age(), p.phone(), p.age() < 18 ? PhoneRelation.PARENT : PhoneRelation.SELF,
            null, Language.valueOf(p.lang()), List.of(), false, null, true, false, null, null);
        UUID id = patients.register(system, p.facility(), np).id();
        patients.selfDeclared(p.tenant(), id, null, null, "WEB_BOOKING");     // DEV-024: how the record began
        return id;
    }

    static String normal(String name) { return name == null ? "" : name.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{M}]+", " ").strip(); }
    private static Integer parseInt(String s) { try { return s == null ? null : Integer.valueOf(s.strip()); } catch (NumberFormatException e) { return null; } }
}
