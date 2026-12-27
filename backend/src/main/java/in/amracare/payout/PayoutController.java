package in.amracare.payout;

import in.amracare.api.Idempotent;
import in.amracare.identity.*;
import in.amracare.payout.PayoutDtos.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** DEV-075 payout rules (PAYOUT_MANAGE) and payout months (PAYROLL_VIEW; closing PAYROLL_APPROVE). Payouts checks the permissions. */
@RestController
@Tag(name = "payouts", description = "Doctors' payout rules and payout lines")
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
class PayoutController {
    private final Payouts payouts;
    private final Statements statements;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    PayoutController(Payouts payouts, Statements statements, CurrentUserProvider users, WorkingBranch branch) { this.payouts = payouts; this.statements = statements; this.users = users; this.branch = branch; }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    @GetMapping("/api/payout-rules")
    @Operation(operationId = "listPayoutRules", summary = "The hospital's payout rules, newest first within each doctor and charge")
    List<Rule> rules() { CurrentUser u = user(); return payouts.listRules(u, branch.current(u)); }

    @PostMapping(value = "/api/payout-rules", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "addPayoutRule", summary = "Add a rule from a date (today or later); it replaces the rule of the same scope from that date")
    List<Rule> add(@Valid @RequestBody NewRule in) { CurrentUser u = user(); return payouts.addRule(u, branch.current(u), in); }

    @GetMapping("/api/payouts/months")
    @Operation(operationId = "listPayoutMonths", summary = "The last twelve months' payout totals and which are closed")
    List<MonthSummary> months() { CurrentUser u = user(); return payouts.months(u, branch.current(u)); }

    @GetMapping("/api/payouts/months/{month}")
    @Operation(operationId = "getPayoutMonth", summary = "A month's payout lines and each doctor's total (month as YYYY-MM)")
    Month month(@PathVariable @Pattern(regexp = PayoutDtos.MONTH) String month) { CurrentUser u = user(); return payouts.month(u, branch.current(u), month); }

    @PostMapping(value = "/api/payouts/months/{month}/close", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "closePayoutMonth", summary = "EC-54: close a month that is over (PAYROLL_APPROVE); its lines never change after")
    Month close(@PathVariable @Pattern(regexp = PayoutDtos.MONTH) String month, @Valid @RequestBody Close in) {
        CurrentUser u = user(); return payouts.close(u, branch.current(u), month, in);
    }

    // ---------------------------------------------------------------- DEV-076 statements with TDS

    @GetMapping("/api/payout-doctors")
    @Operation(operationId = "listPayoutDoctors", summary = "Each active doctor's engagement (visiting or salaried) and PAN, for TDS")
    List<Doctor> doctors() { CurrentUser u = user(); return statements.doctors(u, branch.current(u)); }

    @PutMapping(value = "/api/payout-doctors/{doctorId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "savePayoutDoctor", summary = "Set a doctor's engagement and PAN (the version read; 0 the first time)")
    List<Doctor> saveDoctor(@PathVariable java.util.UUID doctorId, @Valid @RequestBody SaveDoctor in) { CurrentUser u = user(); return statements.saveDoctor(u, branch.current(u), doctorId, in); }

    @GetMapping("/api/payout-settings")
    @Operation(operationId = "getPayoutSetting", summary = "TDS on professional fees: rates and the tax year's threshold")
    Setting setting() { CurrentUser u = user(); return statements.setting(u, branch.current(u)); }

    @PutMapping(value = "/api/payout-settings", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "savePayoutSetting", summary = "Change the TDS rates or threshold (applies to statements written after)")
    Setting saveSetting(@Valid @RequestBody SaveSetting in) { CurrentUser u = user(); return statements.saveSetting(u, branch.current(u), in); }

    @GetMapping("/api/payouts/months/{month}/statements")
    @Operation(operationId = "listPayoutStatements", summary = "The doctors' statements of a closed month (none while it is open)")
    List<Statement> statements(@PathVariable @Pattern(regexp = PayoutDtos.MONTH) String month) { CurrentUser u = user(); return statements.forMonth(u, branch.current(u), month); }

    @GetMapping(value = "/api/payout-statements/{id}/print", produces = MediaType.TEXT_HTML_VALUE)
    @Operation(operationId = "printPayoutStatement", summary = "A doctor's statement to print (audited)")
    org.springframework.http.ResponseEntity<String> print(@PathVariable java.util.UUID id) {
        CurrentUser u = user();
        return org.springframework.http.ResponseEntity.ok().contentType(new MediaType("text", "html", java.nio.charset.StandardCharsets.UTF_8))
            .header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'").header("Cache-Control", "no-store")
            .body(statements.print(u, branch.current(u), id));
    }
}
