package in.amracare.sync;

import in.amracare.billing.Bills;
import in.amracare.billing.Payments;
import in.amracare.devices.Devices;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.identity.StaffNames;
import in.amracare.numbering.NumberSeries;
import in.amracare.opd.QueueDtos;
import in.amracare.opd.TokenQueue;
import in.amracare.patient.PatientDtos;
import in.amracare.patient.PatientRegistry;
import in.amracare.patient.PatientTypes;
import in.amracare.shared.Ids;
import in.amracare.shared.IstClock;
import in.amracare.shared.Money;
import in.amracare.shared.Refused;
import in.amracare.shared.UserError;
import in.amracare.sync.SyncDtos.*;
import in.amracare.tenancy.TenantScope;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.util.*;

/**
 * DEV-043 (handbook 9aa): applies work done on an offline counter. A device sends its commands in its own order (seq).
 * Each is applied once (by commandId: sent again, the first answer is given again), only after the one before it, in
 * its own transaction (EC-56, EC-60: a power cut on either side leaves nothing half done). A command that breaks a
 * business rule is kept as REJECTED and the device goes on; one this user may not do, or a removed device, stops the
 * batch without using the command. Patient changes are merged field by field: a field nobody else changed takes the
 * device's value, one changed both here and there waits for a supervisor (EC-57). Bills and receipts made offline keep
 * the numbers the counter printed, from the device's own series; money is never merged.
 */
@Service
public class Sync {
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final Devices devices;
    private final PatientRegistry patients;
    private final TokenQueue queue;
    private final Bills bills;
    private final Payments payments;
    private final NumberSeries numbers;
    private final Clock clock;
    private final JsonMapper json = JsonMapper.builder().build();

    Sync(JdbcClient jdbc, PlatformTransactionManager txm, Devices devices, PatientRegistry patients, TokenQueue queue, Bills bills, Payments payments,
         NumberSeries numbers, Clock clock) {
        this.jdbc = jdbc; this.tx = new TransactionTemplate(txm); this.devices = devices; this.patients = patients; this.queue = queue; this.bills = bills;
        this.payments = payments; this.numbers = numbers; this.clock = clock;
    }

    public SyncResponse apply(CurrentUser user, UUID workingBranch, String deviceHeader, SyncRequest in) {
        List<Result> out = new ArrayList<>();
        List<Command> commands = in.commands().stream().sorted(Comparator.comparingLong(Command::seq)).toList();
        for (Command c : commands) {
            Result r;
            try {
                r = tx.execute(s -> applyOne(user, workingBranch, deviceHeader, c));
            } catch (UserError e) {
                r = tx.execute(s -> reject(user, deviceHeader, c, e));
            } catch (Access.Denied e) {
                r = new Result(c.commandId(), c.seq(), Status.STOPPED, "forbidden", "You are not allowed to do this offline work; someone who is should sync.", null, null, null, null, null);
            } catch (Refused e) {
                r = new Result(c.commandId(), c.seq(), Status.STOPPED, e.code(), e.getMessage(), null, null, null, null, null);
            }
            out.add(r);
            if (r.status() == Status.STOPPED || r.status() == Status.WAITING) break;
        }
        long last = tx.execute(s -> devices.lockActive(user, deviceHeader).lastSeq());
        return new SyncResponse(out, last);
    }

    @Transactional
    public SyncState state(CurrentUser user, String deviceHeader) {
        var d = devices.lockActive(user, deviceHeader);
        LocalDate today = new IstClock(clock).today();
        return new SyncState(d.id(), d.code(), d.lastSeq(), IstClock.financialYear(today),
            numbers.current(user.tenantId(), d.facilityId(), "bill:" + d.code(), today), numbers.current(user.tenantId(), d.facilityId(), "receipt:" + d.code(), today));
    }

    // ---------------------------------------------------------------- one command

    private Result applyOne(CurrentUser user, UUID workingBranch, String header, Command c) {
        conflicts.get().clear();
        var d = devices.lockActive(user, header);
        var done = stored(c.commandId());
        if (done.isPresent()) return done.get();
        if (c.seq() <= d.lastSeq())
            return new Result(c.commandId(), c.seq(), Status.REJECTED, "seq-used", "This device already sent a different command with this number.", null, null, null, null, null);
        if (c.seq() != d.lastSeq() + 1)
            return new Result(c.commandId(), c.seq(), Status.WAITING, "send-earlier-first", "Send command " + (d.lastSeq() + 1) + " first.", null, null, null, null, null);
        if (!d.facilityId().equals(workingBranch))   // the branch comes from WorkingBranch; the device must be registered there
            throw new Refused("device-other-branch", "This device is registered for another branch. Choose that branch to send its offline work.");
        UUID branch = d.facilityId();
        Result r = switch (c.type()) {
            case PATIENT_REGISTER -> register(user, branch, d, c);
            case PATIENT_UPDATE -> update(user, branch, d, c);
            case QUEUE_CHECKIN -> checkin(user, c);
            case BILL_CASH -> billCash(user, branch, d, c);
        };
        TenantScope.apply(jdbc, user.tenantId());
        jdbc.sql("""
            INSERT INTO sync_command (command_id, tenant_id, facility_id, device_id, seq, type, status, result, done_at, done_by_name, synced_at, synced_by)
            VALUES (?, ?, ?, ?, ?, ?, 'APPLIED', ?::jsonb, ?, ?, ?, ?)""")
            .params(c.commandId(), user.tenantId(), branch, d.id(), c.seq(), c.type().wire(), json.writeValueAsString(r), Timestamp.from(c.doneAt()),
                c.doneByName().strip(), Timestamp.from(clock.instant()), user.userId()).update();
        for (var k : conflicts.get()) insertConflict(user, branch, d, c, k);
        conflicts.get().clear();
        devices.advance(d.id(), c.seq());
        return r;
    }

    /** A business rule refused it: kept as REJECTED (staff see why) and the device's next command can follow. */
    private Result reject(CurrentUser user, String header, Command c, UserError e) {
        var d = devices.lockActive(user, header);
        var done = stored(c.commandId());
        if (done.isPresent()) return done.get();
        if (c.seq() != d.lastSeq() + 1)
            return new Result(c.commandId(), c.seq(), Status.WAITING, "send-earlier-first", "Send command " + (d.lastSeq() + 1) + " first.", null, null, null, null, null);
        Result r = new Result(c.commandId(), c.seq(), Status.REJECTED, e.code(), e.getMessage(), null, null, null, null, null);
        jdbc.sql("""
            INSERT INTO sync_command (command_id, tenant_id, facility_id, device_id, seq, type, status, result, error_code, error, done_at, done_by_name, synced_at, synced_by)
            VALUES (?, ?, ?, ?, ?, ?, 'REJECTED', ?::jsonb, ?, ?, ?, ?, ?, ?)""")
            .params(c.commandId(), user.tenantId(), d.facilityId(), d.id(), c.seq(), c.type().wire(), json.writeValueAsString(r), e.code(),
                cut(e.getMessage(), 500), Timestamp.from(c.doneAt()), c.doneByName().strip(), Timestamp.from(clock.instant()), user.userId()).update();
        devices.advance(d.id(), c.seq());
        return r;
    }

    private Optional<Result> stored(UUID commandId) {
        return jdbc.sql("SELECT result::text FROM sync_command WHERE command_id = ?").param(commandId).query(String.class).optional()
            .map(t -> json.readValue(t, Result.class));
    }

    // ---------------------------------------------------------------- the kinds of work

    private Result register(CurrentUser user, UUID branch, Devices.DeviceRef d, Command c) {
        Access.require(user, Permission.PATIENT_REGISTER, branch);
        var p = need(c.patient(), "patient");
        var sex = PatientTypes.Sex.valueOf(p.sex());
        var dupes = patients.duplicates(user, new PatientDtos.DuplicateQuery(p.fullName(), sex, p.dateOfBirth(), p.ageYears(), p.phone()));
        var detail = patients.registerAs(user, branch, new PatientDtos.NewPatient(p.fullName(), sex, p.dateOfBirth(), p.ageYears(), p.phone(), null, p.locality(),
            p.preferredLanguage() == null ? null : PatientTypes.Language.valueOf(p.preferredLanguage()), List.of(), false, null, true, false, null, null), p.patientId());
        TenantScope.apply(jdbc, user.tenantId());
        if (!dupes.isEmpty())   // EC-02 could not be checked on the counter: a supervisor decides whether to merge
            conflict(user, branch, d, c, detail.id(), "DUPLICATE", null, null, null,
                "May be the same person as " + String.join(", ", dupes.stream().limit(5).map(x -> x.number() + " " + x.fullName()).toList()));
        return new Result(c.commandId(), c.seq(), Status.APPLIED, null, null, detail.number(), null, null, null, null);
    }

    /** EC-57: field by field. Unchanged here since the device read it → the device's value; changed here too → a supervisor decides. */
    private Result update(CurrentUser user, UUID branch, Devices.DeviceRef d, Command c) {
        Access.require(user, Permission.PATIENT_REGISTER, branch);
        var ch = need(c.change(), "change");
        var now = patients.get(user, ch.patientId()).orElseThrow(() -> new UserError("patient-not-found", "That patient was not found."));
        Map<String, String> next = new LinkedHashMap<>(Map.of("fullName", now.fullName(), "sex", now.sex() == null ? "" : now.sex().name(),
            "phone", nz(now.phone()), "locality", nz(now.locality()), "preferredLanguage", now.preferredLanguage().name()));
        int conflicts = 0, applied = 0;
        TenantScope.apply(jdbc, user.tenantId());
        for (var e : ch.changes().entrySet()) {
            String field = e.getKey(), cur = next.get(field), from = nz(e.getValue().from()), to = nz(e.getValue().to());
            if (same(field, cur, to)) continue;                         // already so
            if (same(field, cur, from)) { next.put(field, to); applied++; continue; }   // nobody else changed it
            conflict(user, branch, d, c, ch.patientId(), "FIELD", field, cur, to, null);
            conflicts++;
        }
        if (applied > 0) {
            patients.update(user, branch, ch.patientId(), new PatientDtos.PatientUpdate(next.get("fullName"), PatientTypes.Sex.valueOf(next.get("sex")), null, null,
                blankNull(next.get("phone")), now.phoneRelation(), blankNull(next.get("locality")), PatientTypes.Language.valueOf(next.get("preferredLanguage")),
                now.allergies(), now.version(), null, null));
            TenantScope.apply(jdbc, user.tenantId());
        }
        return new Result(c.commandId(), c.seq(), Status.APPLIED, null, null, now.number(), null, null, null, conflicts);
    }

    private Result checkin(CurrentUser user, Command c) {
        var k = need(c.checkin(), "checkin");
        var token = queue.issueAt(user, new QueueDtos.NewToken(k.sessionKey(), k.patientId(), k.emergency(), k.note(), true), c.doneAt());
        return new Result(c.commandId(), c.seq(), Status.APPLIED, null, null, token.patientNumber(), token.number(), null, null, null);
    }

    private Result billCash(CurrentUser user, UUID branch, Devices.DeviceRef d, Command c) {
        var b = need(c.bill(), "bill");
        LocalDate date = c.doneAt().atZone(IstClock.IST).toLocalDate();
        var lines = b.lines().stream().map(l -> new Bills.OfflineLine(l.chargeItemId(), l.description().strip(), l.sacCode(), l.qty(),
            Money.parse(l.unitPrice()).paise(), l.discount() == null ? 0 : Money.parse(l.discount()).paise(), new BigDecimal(l.taxRate()))).toList();
        var bill = bills.recordOffline(user, branch, b.billId(), b.patientId(), lines, d.code(), b.billNumber(), date, c.doneAt());
        String receipt = null;
        if (b.cash() != null && Money.parse(b.cash()).paise() > 0) {
            if (b.receiptNumber() == null) throw new UserError("receipt-number-missing", "Cash was taken offline without a receipt number.");
            receipt = payments.recordOfflineCash(user, branch, b.billId(), Money.parse(b.cash()).paise(), d.code(), b.receiptNumber(), date, c.doneAt()).number();
        }
        return new Result(c.commandId(), c.seq(), Status.APPLIED, null, null, bill.patientNumber(), null, bill.number(), receipt, null);
    }

    // ---------------------------------------------------------------- conflicts (EC-57)

    @Transactional
    public List<Conflict> conflicts(CurrentUser user, UUID branch) {
        Access.require(user, Permission.PATIENT_MERGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        return jdbc.sql("""
                SELECT c.*, p.full_name, p.mrn, d.name AS device_name, s.done_by_name, s.done_at FROM sync_conflict c JOIN patient p ON p.id = c.patient_id
                JOIN device d ON d.id = c.device_id JOIN sync_command s ON s.command_id = c.command_id
                WHERE c.facility_id = ? AND c.status = 'OPEN' ORDER BY c.created_at LIMIT 200""").param(branch)
            .query((rs, n) -> new Conflict(rs.getObject("id", UUID.class), rs.getObject("patient_id", UUID.class), rs.getString("full_name"), rs.getString("mrn"),
                ConflictKind.valueOf(rs.getString("kind")), rs.getString("field"), rs.getString("server_value"), rs.getString("device_value"), rs.getString("detail"),
                rs.getString("device_name"), rs.getString("done_by_name"), rs.getTimestamp("done_at").toInstant(), rs.getString("status"))).list();
    }

    /** KEEP: the record stays as it is; USE_DEVICE: the device's value is written; NOTED: a possible duplicate was looked at (merge it on Reception if so). */
    @Transactional
    public List<Conflict> resolve(CurrentUser user, UUID branch, UUID id, Resolve in) {
        Access.require(user, Permission.PATIENT_MERGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        record C(String kind, String field, String value, UUID patient) {}
        var c = jdbc.sql("SELECT kind, field, device_value, patient_id FROM sync_conflict WHERE id = ? AND facility_id = ? AND status = 'OPEN' FOR UPDATE").params(id, branch)
            .query((rs, n) -> new C(rs.getString(1), rs.getString(2), rs.getString(3), rs.getObject(4, UUID.class))).optional()
            .orElseThrow(() -> new UserError("conflict-not-open", "That difference was already dealt with."));
        String status = switch (in.choice()) {
            case "KEEP" -> "KEPT";
            case "NOTED" -> { if (!c.kind().equals("DUPLICATE")) throw new UserError("conflict-choice", "Choose which value to keep."); yield "NOTED"; }
            default -> {
                if (!c.kind().equals("FIELD")) throw new UserError("conflict-choice", "A possible duplicate is merged on Reception.");
                var now = patients.get(user, c.patient()).orElseThrow(() -> new UserError("patient-not-found", "That patient was not found."));
                String v = nz(c.value());
                patients.update(user, branch, c.patient(), new PatientDtos.PatientUpdate(
                    c.field().equals("fullName") ? v : now.fullName(), c.field().equals("sex") ? PatientTypes.Sex.valueOf(v) : now.sex(), null, null,
                    c.field().equals("phone") ? blankNull(v) : now.phone(), now.phoneRelation(), c.field().equals("locality") ? blankNull(v) : now.locality(),
                    c.field().equals("preferredLanguage") ? PatientTypes.Language.valueOf(v) : now.preferredLanguage(), now.allergies(), now.version(), null, null));
                TenantScope.apply(jdbc, user.tenantId());
                yield "USED_DEVICE";
            }
        };
        jdbc.sql("UPDATE sync_conflict SET status = ?, resolved_at = ?, resolved_by = ?, resolved_name = ? WHERE id = ?")
            .params(status, Timestamp.from(clock.instant()), user.userId(), StaffNames.of(user), id).update();
        return conflicts(user, branch);
    }

    private record NewConflict(UUID patient, String kind, String field, String server, String device, String detail) {}
    /** Differences found while applying a command; written after its sync_command row, which they refer to. */
    private final ThreadLocal<List<NewConflict>> conflicts = ThreadLocal.withInitial(ArrayList::new);

    private void conflict(CurrentUser user, UUID branch, Devices.DeviceRef d, Command c, UUID patient, String kind, String field, String server, String device, String detail) {
        conflicts.get().add(new NewConflict(patient, kind, field, server, device, detail));
    }

    private void insertConflict(CurrentUser user, UUID branch, Devices.DeviceRef d, Command c, NewConflict k) {
        UUID patient = k.patient(); String kind = k.kind(), field = k.field(), server = k.server(), device = k.device(), detail = k.detail();
        jdbc.sql("""
            INSERT INTO sync_conflict (id, tenant_id, facility_id, device_id, command_id, patient_id, kind, field, server_value, device_value, detail, status, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'OPEN', ?)""")
            .params(Ids.newId(), user.tenantId(), branch, d.id(), c.commandId(), patient, kind, field, cut(server, 200), cut(device, 200), cut(detail, 300),
                Timestamp.from(clock.instant())).update();
    }

    // ---------------------------------------------------------------- helpers

    private static <T> T need(T part, String name) {
        if (part == null) throw new UserError("command-incomplete", "The command has no " + name + " part.");
        return part;
    }

    /** Phones compare by their last 10 digits (+91 98220 41112 is 9822041112); other fields as written, ignoring case and spaces. */
    private static boolean same(String field, String a, String b) {
        if (field.equals("phone")) return digits(a).equals(digits(b));
        return nz(a).strip().equalsIgnoreCase(nz(b).strip());
    }

    private static String digits(String s) { String d = nz(s).replaceAll("\\D", ""); return d.length() > 10 ? d.substring(d.length() - 10) : d; }
    private static String nz(String s) { return s == null ? "" : s; }
    private static String blankNull(String s) { return s == null || s.isBlank() ? null : s; }
    private static String cut(String s, int max) { return s == null ? null : s.length() > max ? s.substring(0, max) : s; }
}
