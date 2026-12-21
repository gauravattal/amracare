package in.amracare.onboarding;

import in.amracare.audit.AuditLog;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.numbering.NumberSeries;
import in.amracare.onboarding.OnboardingDtos.*;
import in.amracare.shared.IndianMobile;
import in.amracare.shared.UserError;
import in.amracare.staff.StaffMembers;
import in.amracare.tenancy.TenantScope;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.*;

/**
 * DEV-020 (handbook 9ag): what a new hospital sets up after signup, all SETTINGS_MANAGE (admins and owners): the
 * checklist, hospital details, branches (each with its patient-number series; owners get every new branch) and
 * departments. Doctors, prices, medicines, staff, messages and privacy have their own screens; the checklist counts them.
 */
@Service
public class Setup {
    private final JdbcClient jdbc;
    private final NumberSeries numbers;
    private final StaffMembers staff;
    private final AuditLog audit;
    private final Clock clock;

    Setup(JdbcClient jdbc, NumberSeries numbers, StaffMembers staff, AuditLog audit, Clock clock) {
        this.jdbc = jdbc; this.numbers = numbers; this.staff = staff; this.audit = audit; this.clock = clock;
    }

    private void enter(CurrentUser user, UUID branch) {
        Access.require(user, Permission.SETTINGS_MANAGE, branch);
        TenantScope.apply(jdbc, user.tenantId());
    }
    private long count(String sql) { return jdbc.sql(sql).query(Long.class).single(); }

    // ---------------------------------------------------------------- checklist

    /** The steps in order; done when the hospital has what the step needs. Optional steps never hold up the rest. */
    @Transactional
    public Checklist checklist(CurrentUser user, UUID branch) {
        enter(user, branch);
        var h = hospital();
        long branchesWithout = count("SELECT count(*) FROM facility WHERE active AND (address IS NULL OR phone IS NULL)");
        List<SetupStep> steps = List.of(
            new SetupStep("hospital", h.phone() != null && h.kind() != null && branchesWithout == 0, count("SELECT count(*) FROM facility WHERE active"), false),
            new SetupStep("departments", count("SELECT count(*) FROM department WHERE active") > 0, count("SELECT count(*) FROM department WHERE active"), false),
            new SetupStep("doctors", count("SELECT count(*) FROM doctor WHERE active") > 0, count("SELECT count(*) FROM doctor WHERE active"), false),
            new SetupStep("schedules", count("SELECT count(*) FROM schedule_rule") > 0, count("SELECT count(*) FROM schedule_rule"), false),
            new SetupStep("prices", count("SELECT count(*) FROM charge_item WHERE active") > 0, count("SELECT count(*) FROM charge_item WHERE active"), false),
            new SetupStep("messages", count("SELECT count(*) FROM notification_setting") > 0, 0, false),
            new SetupStep("staff", count("SELECT count(*) FROM staff_member WHERE status <> 'DISABLED'") > 1, count("SELECT count(*) FROM staff_member WHERE status <> 'DISABLED'"), true),
            new SetupStep("medicines", count("SELECT count(*) FROM drug") > 0, count("SELECT count(*) FROM drug"), true),
            new SetupStep("lab", count("SELECT count(*) FROM lab_test") > 0, count("SELECT count(*) FROM lab_test"), true),
            new SetupStep("privacy", count("SELECT count(*) FROM privacy_setting") > 0, 0, true));
        int required = (int) steps.stream().filter(s -> !s.optional()).count();
        int done = (int) steps.stream().filter(s -> !s.optional() && s.done()).count();
        return new Checklist(h.name(), h.code(), done, required, steps);
    }

    // ---------------------------------------------------------------- hospital

    @Transactional
    public HospitalDetails hospital(CurrentUser user, UUID branch) { enter(user, branch); return hospital(); }

    private HospitalDetails hospital() {
        return jdbc.sql("SELECT name, code, city, kind, phone FROM tenant WHERE id = current_tenant()").query((rs, n) -> new HospitalDetails(
            rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4) == null ? null : HospitalKind.valueOf(rs.getString(4)), rs.getString(5))).single();
    }

    @Transactional
    public HospitalDetails saveHospital(CurrentUser user, UUID branch, SaveHospital in) {
        enter(user, branch);
        String phone = phone(in.phone());
        jdbc.sql("UPDATE tenant SET name = ?, city = ?, kind = ?, phone = ? WHERE id = current_tenant()")
            .params(in.name().strip(), in.city().strip(), in.kind().name(), phone).update();
        audit.record("tenant.updated", "tenant", user.tenantId(), branch, Map.of("name", in.name().strip(), "kind", in.kind().name()));
        return hospital();
    }

    /** A mobile or landline written as +91 and 10 digits; empty is none. */
    static String phone(String typed) {
        if (typed == null || typed.isBlank()) return null;
        var mobile = IndianMobile.parse(typed);
        if (mobile.isPresent()) return mobile.get().e164();
        String digits = typed.replaceAll("[^0-9]", "").replaceFirst("^(91|0)", "");
        if (digits.length() == 10) return "+91" + digits;
        throw new UserError("bad-phone", "Enter a 10-digit phone number with its area code, like 0721 2551234.");
    }
    static String gstin(String typed) {
        if (typed == null || typed.isBlank()) return null;
        String g = typed.strip().toUpperCase(Locale.ROOT);
        if (!g.matches("[0-9]{2}[A-Z0-9]{13}")) throw new UserError("bad-gstin", "A GSTIN is 15 letters and digits, starting with the state code, like 27AAAPL1234C1ZV.");
        return g;
    }

    // ---------------------------------------------------------------- branches

    @Transactional
    public List<BranchDetails> branches(CurrentUser user, UUID branch) {
        enter(user, branch);
        return jdbc.sql("""
                SELECT f.*, (SELECT prefix FROM number_series_config c WHERE c.facility_id = f.id AND c.series = 'mrn') AS mrn_prefix
                FROM facility f ORDER BY f.active DESC, f.created_at, f.name""").query(this::branch).list();
    }

    private BranchDetails branch(ResultSet rs, int n) throws SQLException {
        return new BranchDetails(rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("address"), rs.getString("phone"),
            rs.getString("gstin"), rs.getString("registration_number"), rs.getInt("beds"), rs.getBoolean("active"), rs.getString("mrn_prefix"));
    }

    @Transactional
    public BranchMade addBranch(CurrentUser user, UUID branch, NewBranch in) {
        enter(user, branch);
        String prefix = in.mrnPrefix().strip().toUpperCase(Locale.ROOT);
        if (!prefix.matches("[A-Z0-9]{1,4}")) throw new UserError("bad-prefix", "A prefix is 1 to 4 capital letters or digits, like SAI2.");
        if (jdbc.sql("SELECT count(*) FROM number_series_config WHERE series = 'mrn' AND prefix = ?").param(prefix).query(Long.class).single() > 0)
            throw new UserError("prefix-in-use", "Another branch prints patient numbers with " + prefix + ". Choose another.");
        String temp = ("T" + prefix).substring(0, Math.min(4, prefix.length() + 1));
        if (temp.equals(prefix)) temp = "TMP" + prefix.charAt(prefix.length() - 1);
        UUID id = UUID.randomUUID();
        try {
            jdbc.sql("""
                    INSERT INTO facility (id, tenant_id, name, address, phone, gstin, registration_number, beds, created_at)
                    VALUES (?, current_tenant(), ?, ?, ?, ?, ?, ?, ?)""")
                .params(id, in.name().strip(), blank(in.address()), phone(in.phone()), gstin(in.gstin()), blank(in.registrationNumber()),
                    in.beds() == null ? 0 : in.beds(), Timestamp.from(clock.instant())).update();
        } catch (DuplicateKeyException e) {
            throw new UserError("branch-exists", "There is already a branch with that name.");
        }
        numbers.configure(user.tenantId(), id, "mrn", prefix);
        numbers.configure(user.tenantId(), id, "mrn-temp", temp);
        int logins = staff.addBranch(user.tenantId(), id, user.userId());
        audit.record("facility.created", "facility", id, branch, Map.of("name", in.name().strip(), "mrnPrefix", prefix, "loginsUpdated", logins));
        return new BranchMade(one(id), logins);
    }

    @Transactional
    public BranchDetails updateBranch(CurrentUser user, UUID branch, UUID id, BranchUpdate in) {
        enter(user, branch);
        if (!in.active() && count("SELECT count(*) FROM facility WHERE active") <= 1
            && jdbc.sql("SELECT active FROM facility WHERE id = ?").param(id).query(Boolean.class).optional().orElse(false))
            throw new UserError("last-branch", "The hospital needs at least one open branch.");
        int n = jdbc.sql("UPDATE facility SET name = ?, address = ?, phone = ?, gstin = ?, registration_number = ?, beds = ?, active = ? WHERE id = ?")
            .params(in.name().strip(), blank(in.address()), phone(in.phone()), gstin(in.gstin()), blank(in.registrationNumber()), in.beds(), in.active(), id)
            .update();
        if (n == 0) throw new UserError("branch-not-found", "No such branch.");
        audit.record("facility.updated", "facility", id, branch, Map.of("name", in.name().strip(), "active", in.active()));
        return one(id);
    }

    private BranchDetails one(UUID id) {
        return jdbc.sql("""
                SELECT f.*, (SELECT prefix FROM number_series_config c WHERE c.facility_id = f.id AND c.series = 'mrn') AS mrn_prefix
                FROM facility f WHERE f.id = ?""").param(id).query(this::branch).single();
    }
    private static String blank(String s) { return s == null || s.isBlank() ? null : s.strip(); }

    // ---------------------------------------------------------------- departments

    @Transactional
    public List<Department> departments(CurrentUser user, UUID branch) {
        Access.require(user, Permission.SCHEDULE_READ, branch);              // the doctor form lists them too
        TenantScope.apply(jdbc, user.tenantId());
        return jdbc.sql("""
                SELECT d.id, d.name, d.active, (SELECT count(*) FROM doctor x WHERE x.department_id = d.id AND x.active)
                FROM department d ORDER BY d.active DESC, d.name""")
            .query((rs, n) -> new Department(rs.getObject(1, UUID.class), rs.getString(2), rs.getBoolean(3), rs.getLong(4))).list();
    }

    @Transactional
    public Department addDepartment(CurrentUser user, UUID branch, SaveDepartment in) {
        enter(user, branch);
        UUID id = UUID.randomUUID();
        try {
            jdbc.sql("INSERT INTO department (id, tenant_id, name, created_at, created_by) VALUES (?, current_tenant(), ?, ?, ?)")
                .params(id, in.name().strip(), Timestamp.from(clock.instant()), user.userId()).update();
        } catch (DuplicateKeyException e) {
            throw new UserError("department-exists", "There is already a department with that name.");
        }
        audit.record("department.created", "department", id, branch, Map.of("name", in.name().strip()));
        return new Department(id, in.name().strip(), true, 0);
    }

    @Transactional
    public Department updateDepartment(CurrentUser user, UUID branch, UUID id, SaveDepartment in) {
        enter(user, branch);
        boolean active = in.active() == null || in.active();
        try {
            int n = jdbc.sql("UPDATE department SET name = ?, active = ? WHERE id = ?").params(in.name().strip(), active, id).update();
            if (n == 0) throw new UserError("department-not-found", "No such department.");
        } catch (DuplicateKeyException e) {
            throw new UserError("department-exists", "There is already a department with that name.");
        }
        audit.record("department.updated", "department", id, branch, Map.of("name", in.name().strip(), "active", active));
        long doctors = jdbc.sql("SELECT count(*) FROM doctor WHERE department_id = ? AND active").param(id).query(Long.class).single();
        return new Department(id, in.name().strip(), active, doctors);
    }
}
