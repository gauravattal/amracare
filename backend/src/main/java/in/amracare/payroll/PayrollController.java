package in.amracare.payroll;

import in.amracare.api.Idempotent;
import in.amracare.identity.*;
import in.amracare.payroll.PayrollDtos.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/** DEV-079 payroll. Payroll checks the permissions (PAYROLL_VIEW to prepare; PAYROLL_APPROVE to approve and to change the settings). */
@RestController
@Tag(name = "payroll", description = "Salaries, monthly payroll and payslips")
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
class PayrollController {
    private final Payroll payroll;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    PayrollController(Payroll payroll, CurrentUserProvider users, WorkingBranch branch) { this.payroll = payroll; this.users = users; this.branch = branch; }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    @GetMapping("/api/payroll/settings")
    @Operation(operationId = "getPayrollSetting", summary = "Proration rule and which deductions apply")
    Setting setting() { CurrentUser u = user(); return payroll.setting(u, branch.current(u)); }

    @PutMapping(value = "/api/payroll/settings", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "savePayrollSetting", summary = "Change the proration rule and deductions (PAYROLL_APPROVE)")
    Setting save(@Valid @RequestBody Setting in) { CurrentUser u = user(); return payroll.saveSetting(u, branch.current(u), in); }

    @GetMapping("/api/payroll/staff")
    @Operation(operationId = "listPayrollStaff", summary = "Staff with their payroll details and current salary")
    List<Staff> staff() { CurrentUser u = user(); return payroll.staff(u, branch.current(u)); }

    @PutMapping(value = "/api/payroll/staff/{staffId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "savePayrollStaff", summary = "Set a person's sex (for professional tax), joining and leaving days, PAN and UAN")
    List<Staff> saveStaff(@PathVariable UUID staffId, @Valid @RequestBody SaveStaff in) { CurrentUser u = user(); return payroll.saveStaff(u, branch.current(u), staffId, in); }

    @PostMapping(value = "/api/payroll/staff/{staffId}/salaries", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "addSalary", summary = "A salary from a month (not one already paid)")
    List<Staff> addSalary(@PathVariable UUID staffId, @Valid @RequestBody NewSalary in) { CurrentUser u = user(); return payroll.addSalary(u, branch.current(u), staffId, in); }

    @GetMapping("/api/payroll/runs")
    @Operation(operationId = "listPayrollRuns", summary = "The last 24 payrolls with their payslips")
    List<Run> runs() { CurrentUser u = user(); return payroll.runs(u, branch.current(u)); }

    @PostMapping(value = "/api/payroll/runs", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "preparePayroll", summary = "Prepare a month's payroll (a draft)")
    Run prepare(@Valid @RequestBody NewRun in) { CurrentUser u = user(); return payroll.prepare(u, branch.current(u), in); }

    @PostMapping("/api/payroll/runs/{id}/approve")
    @Idempotent
    @Operation(operationId = "approvePayroll", summary = "Approve a draft (owners); each payslip goes to the person on WhatsApp")
    Run approve(@PathVariable UUID id) { CurrentUser u = user(); return payroll.decide(u, branch.current(u), id, true); }

    @PostMapping("/api/payroll/runs/{id}/discard")
    @Idempotent
    @Operation(operationId = "discardPayroll", summary = "Discard a draft (owners) so the month can be prepared again")
    Run discard(@PathVariable UUID id) { CurrentUser u = user(); return payroll.decide(u, branch.current(u), id, false); }

    @GetMapping("/api/payslips/mine")
    @Operation(operationId = "listMyPayslips", summary = "My approved payslips")
    List<Payslip> mine() { CurrentUser u = user(); return payroll.mine(u, branch.current(u)); }
}
