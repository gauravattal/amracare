package in.amracare.reporting;

import in.amracare.identity.*;
import in.amracare.reporting.DashboardDtos.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;

/** DEV-044: the owner dashboard. Dashboard checks REPORTS_VIEW at the working branch. */
@RestController
@Tag(name = "dashboard", description = "The owner's dashboard: patients, OPD, billing and collections by day and branch")
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
class DashboardController {
    private final Dashboard dashboard;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    DashboardController(Dashboard dashboard, CurrentUserProvider users, WorkingBranch branch) { this.dashboard = dashboard; this.users = users; this.branch = branch; }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    @GetMapping("/api/dashboard")
    @Operation(operationId = "getDashboard", summary = "The dashboard for a period (default the last 30 days, at most 366), the period before it, by day and by doctor, with dues and advances held")
    DashboardView view(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                       @RequestParam(defaultValue = "false") boolean allBranches) {
        CurrentUser u = user();
        return dashboard.view(u, branch.current(u), allBranches, from, to);
    }

    @GetMapping("/api/dashboard/branches")
    @Operation(operationId = "compareBranches", summary = "DEV-097: every branch the person sees reports for, side by side, for a period and the period before")
    DashBranches branches(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                          @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        CurrentUser u = user();
        return dashboard.compare(u, branch.current(u), from, to);
    }

    @PostMapping("/api/dashboard/refresh")
    @Operation(operationId = "refreshDashboard", summary = "Recompute the recent days now (otherwise every 5 minutes); at most once every 30 seconds")
    DashRefreshed refresh() { CurrentUser u = user(); return dashboard.refreshNow(u, branch.current(u)); }
}
