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
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    PayoutController(Payouts payouts, CurrentUserProvider users, WorkingBranch branch) { this.payouts = payouts; this.users = users; this.branch = branch; }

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
}
