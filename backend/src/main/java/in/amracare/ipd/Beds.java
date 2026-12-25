package in.amracare.ipd;

import in.amracare.audit.AuditLog;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.ipd.BedDtos.*;
import in.amracare.shared.Ids;
import in.amracare.shared.IstClock;
import in.amracare.shared.UserError;
import in.amracare.tenancy.TenantScope;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;

/**
 * DEV-050 wards, beds and bed classes (handbook 9aj). Admins and owners (SETTINGS_MANAGE) set them up; a bed class's
 * tariff is a ROOM charge in the charge master. Nurses and admins (BED_MANAGE) mark a cleaned bed free and block or
 * unblock beds; only admissions (DEV-051) make a bed OCCUPIED. Everyone who works with patients reads the bed board.
 */
@Service
public class Beds {
    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final Clock clock;
    private final IstClock ist;

    Beds(JdbcClient jdbc, AuditLog audit, Clock clock) { this.jdbc = jdbc; this.audit = audit; this.clock = clock; this.ist = new IstClock(clock); }

    // ---- bed classes (tenant-wide, like the charge master) ----

    @Transactional
    public List<BedClass> classes(CurrentUser user, UUID branch) {
        readBoard(user, branch);
        return jdbc.sql(CLASS_SQL + " ORDER BY c.active DESC, lower(c.name)").query((rs, n) -> bedClass(rs)).list();
    }

    @Transactional
    public BedClass createClass(CurrentUser user, UUID branch, BedClassInput in) {
        Access.require(user, Permission.SETTINGS_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        roomCharge(in.chargeItemId());
        UUID id = Ids.newId();
        try {
            jdbc.sql("INSERT INTO bed_class (id, tenant_id, name, charge_item_id, created_at, created_by) VALUES (?, ?, ?, ?, ?, ?)")
                .params(id, user.tenantId(), in.name().strip(), in.chargeItemId(), now(), user.userId()).update();
        } catch (DuplicateKeyException e) {
            throw new UserError("bed-class-exists", "A bed class with this name already exists.");
        }
        audit.record("ipd.bed_class_added", "bed_class", id, branch, Map.of("name", in.name().strip()));
        return bedClass(id);
    }

    @Transactional
    public BedClass updateClass(CurrentUser user, UUID branch, UUID id, BedClassInput in) {
        Access.require(user, Permission.SETTINGS_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        if (in.version() == null) throw new UserError("bed-class-changed", "Reload and try again.");
        roomCharge(in.chargeItemId());
        boolean active = in.active() == null || in.active();
        if (!active) {
            int inUse = jdbc.sql("SELECT count(*) FROM bed WHERE bed_class_id = ? AND active").param(id).query(Integer.class).single();
            if (inUse > 0) throw new UserError("bed-class-in-use", "Beds still use this class. Move them to another class first.");
        }
        int n;
        try {
            n = jdbc.sql("UPDATE bed_class SET name = ?, charge_item_id = ?, active = ?, version = version + 1 WHERE id = ? AND version = ?")
                .params(in.name().strip(), in.chargeItemId(), active, id, in.version()).update();
        } catch (DuplicateKeyException e) {
            throw new UserError("bed-class-exists", "A bed class with this name already exists.");
        }
        if (n == 0) throw new UserError("bed-class-changed", "Someone else changed this bed class. Reload and try again.");
        audit.record("ipd.bed_class_changed", "bed_class", id, branch, Map.of("name", in.name().strip(), "active", active));
        return bedClass(id);
    }

    // ---- wards and beds (per branch) ----

    @Transactional
    public Ward createWard(CurrentUser user, UUID branch, WardInput in) {
        Access.require(user, Permission.SETTINGS_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        UUID id = Ids.newId();
        try {
            jdbc.sql("INSERT INTO ward (id, tenant_id, facility_id, name, floor, kind, created_at, created_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?)")
                .params(id, user.tenantId(), branch, in.name().strip(), blank(in.floor()), in.kind().name(), now(), user.userId()).update();
        } catch (DuplicateKeyException e) {
            throw new UserError("ward-exists", "This branch already has a ward with this name.");
        }
        audit.record("ipd.ward_added", "ward", id, branch, Map.of("name", in.name().strip(), "kind", in.kind().name()));
        return ward(branch, id);
    }

    @Transactional
    public Ward updateWard(CurrentUser user, UUID branch, UUID id, WardInput in) {
        Access.require(user, Permission.SETTINGS_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        ward(branch, id);
        if (in.version() == null) throw new UserError("ward-changed", "Reload and try again.");
        boolean active = in.active() == null || in.active();
        if (!active) {
            int busy = jdbc.sql("SELECT count(*) FROM bed WHERE ward_id = ? AND active AND status IN ('OCCUPIED', 'CLEANING')").param(id).query(Integer.class).single();
            if (busy > 0) throw new UserError("ward-in-use", "Patients are still in this ward, or beds are being cleaned. Switch it off when it is empty.");
        }
        int n;
        try {
            n = jdbc.sql("UPDATE ward SET name = ?, floor = ?, kind = ?, active = ?, version = version + 1 WHERE id = ? AND facility_id = ? AND version = ?")
                .params(in.name().strip(), blank(in.floor()), in.kind().name(), active, id, branch, in.version()).update();
        } catch (DuplicateKeyException e) {
            throw new UserError("ward-exists", "This branch already has a ward with this name.");
        }
        if (n == 0) throw new UserError("ward-changed", "Someone else changed this ward. Reload and try again.");
        audit.record("ipd.ward_changed", "ward", id, branch, Map.of("name", in.name().strip(), "active", active));
        return ward(branch, id);
    }

    @Transactional
    public Ward addBeds(CurrentUser user, UUID branch, UUID wardId, NewBeds in) {
        Access.require(user, Permission.SETTINGS_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        Ward w = ward(branch, wardId);
        if (!w.active()) throw new UserError("ward-off", "This ward is switched off.");
        BedClass c = bedClass(in.bedClassId());
        if (!c.active()) throw new UserError("bed-class-off", "This bed class is switched off.");
        Set<String> seen = new HashSet<>();
        for (String code : in.codes()) if (!seen.add(code.strip().toUpperCase(Locale.ROOT))) throw new UserError("bed-code-repeated", "Bed " + code + " is listed twice.");
        Timestamp at = now();
        try {
            for (String code : in.codes())
                jdbc.sql("INSERT INTO bed (id, tenant_id, ward_id, bed_class_id, code, status_changed_at, status_changed_by, created_at, created_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)")
                    .params(Ids.newId(), user.tenantId(), wardId, c.id(), code.strip().toUpperCase(Locale.ROOT), at, user.userId(), at, user.userId()).update();
        } catch (DuplicateKeyException e) {
            throw new UserError("bed-exists", "This ward already has a bed with one of these codes.");
        }
        audit.record("ipd.beds_added", "ward", wardId, branch, Map.of("codes", String.join(",", in.codes()), "class", c.name()));
        return ward(branch, wardId);
    }

    @Transactional
    public Bed changeBed(CurrentUser user, UUID branch, UUID bedId, BedChange in) {
        Access.require(user, Permission.SETTINGS_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        Bed b = bed(branch, bedId);
        BedClass c = bedClass(in.bedClassId());
        if (!c.active() && !c.id().equals(b.bedClassId())) throw new UserError("bed-class-off", "This bed class is switched off.");
        if (!in.active() && (b.status() == BedStatus.OCCUPIED || b.status() == BedStatus.CLEANING))
            throw new UserError("bed-in-use", "A patient is in this bed, or it is being cleaned. Switch it off when it is free.");
        int n = jdbc.sql("UPDATE bed SET bed_class_id = ?, active = ?, version = version + 1 WHERE id = ? AND version = ?")
            .params(c.id(), in.active(), bedId, in.version()).update();
        if (n == 0) throw new UserError("bed-changed", "Someone else changed this bed. Reload and try again.");
        audit.record("ipd.bed_changed", "bed", bedId, branch, Map.of("code", b.code(), "class", c.name(), "active", in.active()));
        return bed(branch, bedId);
    }

    /** A nurse's moves: a cleaned bed is free again; a free bed is blocked (repair, isolation) and unblocked. */
    @Transactional
    public Bed setStatus(CurrentUser user, UUID branch, UUID bedId, BedStatusChange in) {
        Access.require(user, Permission.BED_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        Bed b = bed(branch, bedId);
        if (!b.version().equals(in.version())) throw new UserError("bed-changed", "Someone else changed this bed. Reload and try again.");
        BedStatus from = b.status(), to = in.status();
        boolean allowed = (from == BedStatus.CLEANING && to == BedStatus.FREE)
            || (from == BedStatus.FREE && to == BedStatus.BLOCKED)
            || (from == BedStatus.BLOCKED && to == BedStatus.FREE);
        if (!allowed) throw new UserError("bed-move-not-allowed", switch (to) {
            case OCCUPIED -> "A bed is taken by admitting a patient to it.";
            case CLEANING -> "A bed goes to cleaning when its patient is discharged or moved.";
            default -> "This bed cannot go from " + from.name().toLowerCase(Locale.ROOT) + " to " + to.name().toLowerCase(Locale.ROOT) + ".";
        });
        String reason = to == BedStatus.BLOCKED ? Optional.ofNullable(in.reason()).map(String::strip).filter(r -> r.length() >= 3)
            .orElseThrow(() -> new UserError("bed-block-reason", "Say why the bed is blocked.")) : null;
        jdbc.sql("UPDATE bed SET status = ?, blocked_reason = ?, status_changed_at = ?, status_changed_by = ?, version = version + 1 WHERE id = ? AND version = ?")
            .params(to.name(), reason, now(), user.userId(), bedId, in.version()).update();
        if (from == BedStatus.CLEANING)   // DEV-052: the cleaning is done
            jdbc.sql("UPDATE housekeeping_task SET done_at = ?, done_by = ? WHERE bed_id = ? AND done_at IS NULL").params(now(), user.userId(), bedId).update();
        Map<String, Object> details = new LinkedHashMap<>(Map.of("code", b.code(), "from", from.name(), "to", to.name()));
        if (reason != null) details.put("reason", reason);
        audit.record("ipd.bed_status", "bed", bedId, branch, details);
        return bed(branch, bedId);
    }

    // ---- housekeeping (DEV-052) ----

    /** With the bed row locked by the caller: the patient has left, so the bed goes to cleaning and a task opens. */
    void sendToCleaning(CurrentUser user, UUID branch, UUID bedId, HousekeepingReason reason) {
        Timestamp at = now();
        jdbc.sql("UPDATE bed SET status = 'CLEANING', occupied_since = NULL, expected_discharge_on = NULL, status_changed_at = ?, status_changed_by = ?, version = version + 1 WHERE id = ?")
            .params(at, user.userId(), bedId).update();
        jdbc.sql("INSERT INTO housekeeping_task (id, tenant_id, facility_id, bed_id, reason, requested_at, requested_by) VALUES (?, ?, ?, ?, ?, ?, ?)")
            .params(Ids.newId(), user.tenantId(), branch, bedId, reason.name(), at, user.userId()).update();
    }

    /** Beds waiting to be cleaned, longest first, and today's finished cleanings with how long each took. */
    @Transactional
    public Housekeeping housekeeping(CurrentUser user, UUID branch) {
        readBoard(user, branch);
        Instant now = clock.instant();
        Instant dayStart = ist.today().atStartOfDay(IstClock.IST).toInstant();
        String sql = "SELECT t.*, b.code, b.version AS bed_version, w.name AS ward_name FROM housekeeping_task t JOIN bed b ON b.id = t.bed_id JOIN ward w ON w.id = b.ward_id WHERE t.facility_id = ? ";
        List<CleaningTask> open = jdbc.sql(sql + "AND t.done_at IS NULL ORDER BY t.requested_at").param(branch).query((rs, n) -> task(rs, now)).list();
        List<CleaningTask> done = jdbc.sql(sql + "AND t.done_at >= ? ORDER BY t.done_at DESC").params(branch, Timestamp.from(dayStart)).query((rs, n) -> task(rs, now)).list();
        Integer avg = done.isEmpty() ? null : (int) Math.round(done.stream().mapToInt(CleaningTask::minutes).average().orElse(0));
        return new Housekeeping(open, done, avg);
    }

    /** Housekeeping marks a bed cleaned: the task closes and the bed is free (EC-35). */
    @Transactional
    public Bed markCleaned(CurrentUser user, UUID branch, UUID taskId) {
        Access.require(user, Permission.BED_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
        var t = jdbc.sql("SELECT bed_id, done_at FROM housekeeping_task WHERE id = ? AND facility_id = ?").params(taskId, branch)
            .query((rs, n) -> new Object[]{rs.getObject(1, UUID.class), rs.getTimestamp(2)}).optional()
            .orElseThrow(() -> new UserError("task-not-found", "That cleaning task was not found at this branch."));
        if (t[1] != null) throw new UserError("task-done", "This bed has already been marked cleaned.");
        UUID bedId = (UUID) t[0];
        int version = jdbc.sql("SELECT version FROM bed WHERE id = ? FOR UPDATE").param(bedId).query(Integer.class).single();
        return setStatus(user, branch, bedId, new BedStatusChange(BedStatus.FREE, null, version));
    }

    private static CleaningTask task(ResultSet rs, Instant now) throws SQLException {
        Instant req = rs.getTimestamp("requested_at").toInstant();
        Timestamp done = rs.getTimestamp("done_at");
        Instant end = done == null ? now : done.toInstant();
        return new CleaningTask(rs.getObject("id", UUID.class), rs.getObject("bed_id", UUID.class), rs.getString("code"), rs.getString("ward_name"),
            HousekeepingReason.valueOf(rs.getString("reason")), req, done == null ? null : done.toInstant(),
            (int) Math.max(0, Duration.between(req, end).toMinutes()), rs.getInt("bed_version"));
    }

    // ---- the bed board ----

    @Transactional
    public BedBoard board(CurrentUser user, UUID branch, boolean includeInactive) {
        readBoard(user, branch);
        LocalDate today = ist.today();
        List<Ward> wards = jdbc.sql("SELECT * FROM ward WHERE facility_id = ? AND (? OR active) ORDER BY active DESC, lower(name)")
            .params(branch, includeInactive).query((rs, n) -> wardRow(rs)).list();
        Map<UUID, List<Bed>> beds = new HashMap<>();
        jdbc.sql(BED_SQL + " WHERE w.facility_id = ? AND (? OR b.active) ORDER BY b.code").params(branch, includeInactive)
            .query((rs, n) -> bedRow(rs, today)).list().forEach(b -> beds.computeIfAbsent(b.wardId(), k -> new ArrayList<>()).add(b));
        int[] c = new int[BoardState.values().length];
        List<Ward> out = new ArrayList<>();
        for (Ward w : wards) {
            List<Bed> list = sortBeds(beds.getOrDefault(w.id(), List.of()));
            if (w.active()) list.stream().filter(Bed::active).forEach(b -> c[b.boardState().ordinal()]++);
            out.add(new Ward(w.id(), w.name(), w.floor(), w.kind(), w.active(), w.version(), list));
        }
        return new BedBoard(today, new BoardCounts(c[BoardState.FREE.ordinal()], c[BoardState.OCCUPIED.ordinal()], c[BoardState.DISCHARGE_DUE.ordinal()],
            c[BoardState.CLEANING.ordinal()], c[BoardState.BLOCKED.ordinal()]), out);
    }

    /** Beds sorted by their codes as people read them: B2 before B10. */
    static List<Bed> sortBeds(List<Bed> beds) {
        List<Bed> l = new ArrayList<>(beds);
        l.sort(Comparator.comparing((Bed b) -> b.code().replaceAll("[0-9]", "")).thenComparingLong(b -> {
            String d = b.code().replaceAll("[^0-9]", "");
            return d.isEmpty() || d.length() > 15 ? 0 : Long.parseLong(d);
        }).thenComparing(Bed::code));
        return l;
    }

    private void readBoard(CurrentUser user, UUID branch) {
        if (!Access.can(user, Permission.BED_MANAGE, branch) && !Access.can(user, Permission.PATIENT_READ, branch))
            Access.require(user, Permission.SETTINGS_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
    }

    private void roomCharge(UUID chargeItemId) {
        var kind = jdbc.sql("SELECT kind FROM charge_item WHERE id = ? AND active").param(chargeItemId).query(String.class).optional()
            .orElseThrow(() -> new UserError("charge-not-found", "That charge was not found, or it is switched off."));
        if (!kind.equals("ROOM")) throw new UserError("bed-charge-not-room", "A bed class's rate must be a Room charge in the charge master.");
    }

    private static final String CLASS_SQL = "SELECT c.*, ci.name AS charge_name, ci.price_paise FROM bed_class c JOIN charge_item ci ON ci.id = c.charge_item_id";
    private static final String BED_SQL = "SELECT b.*, c.name AS class_name, ci.price_paise FROM bed b JOIN ward w ON w.id = b.ward_id "
        + "JOIN bed_class c ON c.id = b.bed_class_id JOIN charge_item ci ON ci.id = c.charge_item_id";

    BedClass bedClass(UUID id) {
        return jdbc.sql(CLASS_SQL + " WHERE c.id = ?").param(id).query((rs, n) -> bedClass(rs)).optional()
            .orElseThrow(() -> new UserError("bed-class-not-found", "That bed class was not found."));
    }

    Ward ward(UUID branch, UUID id) {
        Ward w = jdbc.sql("SELECT * FROM ward WHERE id = ? AND facility_id = ?").params(id, branch).query((rs, n) -> wardRow(rs)).optional()
            .orElseThrow(() -> new UserError("ward-not-found", "That ward was not found at this branch."));
        LocalDate today = ist.today();
        List<Bed> beds = jdbc.sql(BED_SQL + " WHERE b.ward_id = ?").param(id).query((rs, n) -> bedRow(rs, today)).list();
        return new Ward(w.id(), w.name(), w.floor(), w.kind(), w.active(), w.version(), sortBeds(beds));
    }

    Bed bed(UUID branch, UUID id) {
        return jdbc.sql(BED_SQL + " WHERE b.id = ? AND w.facility_id = ?").params(id, branch).query((rs, n) -> bedRow(rs, ist.today())).optional()
            .orElseThrow(() -> new UserError("bed-not-found", "That bed was not found at this branch."));
    }

    private static BedClass bedClass(ResultSet rs) throws SQLException {
        return new BedClass(rs.getObject("id", UUID.class), rs.getString("name"), rs.getObject("charge_item_id", UUID.class), rs.getString("charge_name"),
            rupees(rs.getLong("price_paise")), rs.getBoolean("active"), rs.getInt("version"));
    }

    private static Ward wardRow(ResultSet rs) throws SQLException {
        return new Ward(rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("floor"), WardKind.valueOf(rs.getString("kind")),
            rs.getBoolean("active"), rs.getInt("version"), List.of());
    }

    static BoardState boardState(BedStatus s, LocalDate expected, LocalDate today) {
        return switch (s) {
            case FREE -> BoardState.FREE;
            case CLEANING -> BoardState.CLEANING;
            case BLOCKED -> BoardState.BLOCKED;
            case OCCUPIED -> expected != null && !expected.isAfter(today) ? BoardState.DISCHARGE_DUE : BoardState.OCCUPIED;
        };
    }

    private static Bed bedRow(ResultSet rs, LocalDate today) throws SQLException {
        BedStatus s = BedStatus.valueOf(rs.getString("status"));
        LocalDate expected = rs.getObject("expected_discharge_on", LocalDate.class);
        Timestamp since = rs.getTimestamp("occupied_since");
        return new Bed(rs.getObject("id", UUID.class), rs.getObject("ward_id", UUID.class), rs.getString("code"), rs.getObject("bed_class_id", UUID.class),
            rs.getString("class_name"), rupees(rs.getLong("price_paise")), s, boardState(s, expected, today), rs.getString("blocked_reason"),
            since == null ? null : since.toInstant().atOffset(ZoneOffset.ofHoursMinutes(5, 30)), expected, rs.getBoolean("active"), rs.getInt("version"));
    }

    /** "1500.00": rupees with paise, as the API writes money. */
    static String rupees(long paise) { return java.math.BigDecimal.valueOf(paise, 2).toPlainString(); }

    private Timestamp now() { return Timestamp.from(clock.instant()); }
    private static String blank(String s) { return s == null || s.isBlank() ? null : s.strip(); }
}
