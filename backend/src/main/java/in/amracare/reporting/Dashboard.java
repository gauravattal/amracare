package in.amracare.reporting;

import in.amracare.identity.Access;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.Permission;
import in.amracare.reporting.DashboardDtos.*;
import in.amracare.shared.IstClock;
import in.amracare.shared.UserError;
import in.amracare.tenancy.Facilities;
import in.amracare.tenancy.TenantScope;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * DEV-044: the owner dashboard (REPORTS_VIEW: owners and admins). Reads only the summary tables kept by
 * DashboardRefresher, never the business tables, so opening it costs the same whatever the hospital's size.
 * The working branch, or every branch where the person has REPORTS_VIEW; up to 366 days, with the period before it
 * for comparison. DEV-062: the figures are read through ReportsDatabase (the replica when there is one).
 */
@Service
public class Dashboard {
    static final int MAX_DAYS = 366;
    static final Duration REFRESH_GAP = Duration.ofSeconds(30);
    private final JdbcClient jdbc;
    private final DashboardRefresher refresher;
    private final Facilities facilities;
    private final Clock clock;
    private final ReportsDatabase reports;

    Dashboard(JdbcClient jdbc, DashboardRefresher refresher, Facilities facilities, Clock clock, ReportsDatabase reports) {
        this.jdbc = jdbc; this.refresher = refresher; this.facilities = facilities; this.clock = clock;
        this.reports = reports;
    }

    /** The branches the dashboard covers: the working one, or all of the person's branches where they may see reports. */
    private List<UUID> branches(CurrentUser user, UUID workingBranch, boolean allBranches) {
        Access.require(user, Permission.REPORTS_VIEW, workingBranch);
        if (!allBranches) return List.of(workingBranch);
        return user.facilityIds().stream().filter(f -> Access.can(user, Permission.REPORTS_VIEW, f)).sorted().toList();
    }

    public DashboardView view(CurrentUser user, UUID workingBranch, boolean allBranches, LocalDate from, LocalDate to) {
        List<UUID> ids = branches(user, workingBranch, allBranches);
        LocalDate today = new IstClock(clock).today();
        LocalDate t = to == null ? today : to;
        LocalDate f = from == null ? t.minusDays(29) : from;
        if (f.isAfter(t)) throw new UserError("dashboard-dates", "The start date must not be after the end date.");
        long len = ChronoUnit.DAYS.between(f, t) + 1;
        if (len > MAX_DAYS) throw new UserError("dashboard-too-long", "Choose at most " + MAX_DAYS + " days.");
        if (lastRefresh(user.tenantId()) == null) refresher.refresh(user.tenantId(), true);   // first open: build the history now

        var named = facilities.named(user.tenantId(), ids).stream().map(b -> new DashBranch(b.id(), b.name())).toList();
        return reports.read(db -> {   // DEV-062: the replica when there is one
            TenantScope.apply(db, user.tenantId());
            String arr = array(ids);
            List<DashDay> days = db.sql("""
                    SELECT day, %s FROM dash_day WHERE facility_id = ANY(CAST(:ids AS uuid[])) AND day BETWEEN :from AND :to GROUP BY day ORDER BY day""".formatted(SUMS))
                .param("ids", arr).param("from", f).param("to", t)
                .query((rs, n) -> new DashDay(rs.getObject("day", LocalDate.class), figures(rs))).list();
            DashFigures totals = period(db, arr, f, t), previous = period(db, arr, f.minusDays(len), f.minusDays(1));
            List<DashDoctor> doctors = db.sql("""
                    SELECT x.doctor_id, d.full_name, sum(x.tokens) AS tokens, sum(x.seen) AS seen, sum(x.no_show) AS no_show
                    FROM dash_doctor_day x JOIN doctor d ON d.id = x.doctor_id
                    WHERE x.facility_id = ANY(CAST(:ids AS uuid[])) AND x.day BETWEEN :from AND :to
                    GROUP BY x.doctor_id, d.full_name HAVING sum(x.tokens) > 0 ORDER BY sum(x.tokens) DESC, d.full_name""")
                .param("ids", arr).param("from", f).param("to", t)
                .query((rs, n) -> new DashDoctor(rs.getObject(1, UUID.class), rs.getString(2), rs.getInt(3), rs.getInt(4), rs.getInt(5))).list();
            DashStanding standing = db.sql("""
                    SELECT coalesce(sum(dues_paise), 0), coalesce(sum(dues_bills), 0), coalesce(sum(advances_paise), 0) FROM dash_now WHERE facility_id = ANY(CAST(? AS uuid[]))""")
                .param(arr).query((rs, n) -> new DashStanding(rupees(rs.getLong(1)), rs.getInt(2), rupees(rs.getLong(3)))).single();
            return new DashboardView(f, t, named, lastRefresh(db, user.tenantId()), totals, previous, fill(days, f, t), doctors, standing);
        });
    }

    /** DEV-097: all the person's branches side by side for the period (from the same summary tables). */
    public DashBranches compare(CurrentUser user, UUID workingBranch, LocalDate from, LocalDate to) {
        List<UUID> ids = branches(user, workingBranch, true);
        LocalDate t = to == null ? new IstClock(clock).today() : to;
        LocalDate f = from == null ? t.minusDays(29) : from;
        if (f.isAfter(t)) throw new UserError("dashboard-dates", "The start date must not be after the end date.");
        long len = ChronoUnit.DAYS.between(f, t) + 1;
        if (len > MAX_DAYS) throw new UserError("dashboard-too-long", "Choose at most " + MAX_DAYS + " days.");
        if (lastRefresh(user.tenantId()) == null) refresher.refresh(user.tenantId(), true);
        var named = facilities.named(user.tenantId(), ids).stream().map(b -> new DashBranch(b.id(), b.name())).sorted(Comparator.comparing(DashBranch::name)).toList();
        return reports.read(db -> {
            TenantScope.apply(db, user.tenantId());
            List<DashBranchRow> rows = new ArrayList<>();
            for (var b : named) {
                String one = array(List.of(b.id()));
                DashStanding standing = db.sql("""
                        SELECT coalesce(sum(dues_paise), 0), coalesce(sum(dues_bills), 0), coalesce(sum(advances_paise), 0) FROM dash_now WHERE facility_id = ANY(CAST(? AS uuid[]))""")
                    .param(one).query((rs, n) -> new DashStanding(rupees(rs.getLong(1)), rs.getInt(2), rupees(rs.getLong(3)))).single();
                rows.add(new DashBranchRow(b, period(db, one, f, t), period(db, one, f.minusDays(len), f.minusDays(1)), standing));
            }
            return new DashBranches(f, t, lastRefresh(db, user.tenantId()), rows, period(db, array(ids), f, t));
        });
    }

    /** "Refresh now": recomputes the recent days, at most once every 30 seconds per hospital. */
    public DashRefreshed refreshNow(CurrentUser user, UUID workingBranch) {
        Access.require(user, Permission.REPORTS_VIEW, workingBranch);
        Instant last = lastRefresh(user.tenantId());
        if (last == null || Duration.between(last, clock.instant()).abs().compareTo(REFRESH_GAP) >= 0) refresher.refresh(user.tenantId(), last == null);
        return new DashRefreshed(lastRefresh(user.tenantId()));
    }

    private Instant lastRefresh(UUID tenant) { return lastRefresh(jdbc, tenant); }

    private static Instant lastRefresh(JdbcClient jdbc, UUID tenant) {
        return jdbc.sql("SELECT refreshed_at FROM dash_tenant WHERE tenant_id = ?").param(tenant)
            .query((rs, n) -> Optional.ofNullable(rs.getTimestamp(1)).map(Timestamp::toInstant)).optional().flatMap(o -> o).orElse(null);
    }

    static final String SUMS = """
            sum(new_patients) AS new_patients, sum(tokens) AS tokens, sum(seen) AS seen, sum(no_show) AS no_show, sum(consultations) AS consultations,
            sum(bills) AS bills, sum(billed_paise) AS billed, sum(pharmacy_paise) AS pharmacy, sum(discount_paise) AS discount,
            sum(cancelled_paise) AS cancelled, sum(cash_paise) AS cash, sum(upi_paise) AS upi, sum(card_paise) AS card, sum(refunds_paise) AS refunds""";

    private static DashFigures period(JdbcClient jdbc, String ids, LocalDate from, LocalDate to) {
        return jdbc.sql("SELECT " + SUMS + " FROM dash_day WHERE facility_id = ANY(CAST(:ids AS uuid[])) AND day BETWEEN :from AND :to")
            .param("ids", ids).param("from", from).param("to", to).query((rs, n) -> figures(rs)).single();
    }

    static DashFigures figures(ResultSet rs) throws SQLException {
        long billed = rs.getLong("billed"), discount = rs.getLong("discount"), cancelled = rs.getLong("cancelled");
        long cash = rs.getLong("cash"), upi = rs.getLong("upi"), card = rs.getLong("card"), refunds = rs.getLong("refunds");
        long collected = cash + upi + card;
        return new DashFigures(rs.getInt("new_patients"), rs.getInt("tokens"), rs.getInt("seen"), rs.getInt("no_show"), rs.getInt("consultations"),
            rs.getInt("bills"), rupees(billed), rupees(rs.getLong("pharmacy")), rupees(discount), rupees(cancelled), rupees(billed - discount - cancelled),
            rupees(cash), rupees(upi), rupees(card), rupees(collected), rupees(refunds), rupees(collected - refunds));
    }

    static final DashFigures ZERO = new DashFigures(0, 0, 0, 0, 0, 0, "0.00", "0.00", "0.00", "0.00", "0.00", "0.00", "0.00", "0.00", "0.00", "0.00", "0.00");

    /** Every day of the period, zero where no summary row exists (before the hospital's first activity). */
    private static List<DashDay> fill(List<DashDay> days, LocalDate from, LocalDate to) {
        Map<LocalDate, DashDay> by = new HashMap<>();
        days.forEach(d -> by.put(d.date(), d));
        List<DashDay> out = new ArrayList<>();
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) out.add(by.getOrDefault(d, new DashDay(d, ZERO)));
        return out;
    }

    /** Branch ids as a PostgreSQL array literal (a named array parameter would be expanded into a list). */
    static String array(Collection<UUID> ids) {
        return "{" + String.join(",", ids.stream().map(UUID::toString).toList()) + "}";
    }

    static String rupees(long paise) {
        String sign = paise < 0 ? "-" : "";
        long a = Math.abs(paise);
        return sign + (a / 100) + "." + String.format("%02d", a % 100);
    }
}
