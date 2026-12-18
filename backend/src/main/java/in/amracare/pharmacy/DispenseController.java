package in.amracare.pharmacy;

import in.amracare.api.Idempotent;
import in.amracare.identity.*;
import in.amracare.pharmacy.DispenseDtos.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** DEV-037 dispensing, alerts, the Schedule H1 register, recalls, quarantine and write-offs. Dispensing checks the permissions. */
@RestController
@Tag(name = "dispensing", description = "Dispensing against prescriptions, recalls, quarantine, write-offs and the Schedule H1 register")
@RequestMapping(value = "/api", produces = MediaType.APPLICATION_JSON_VALUE)
class DispenseController {
    private final Dispensing dispensing;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    DispenseController(Dispensing dispensing, CurrentUserProvider users, WorkingBranch branch) { this.dispensing = dispensing; this.users = users; this.branch = branch; }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    @GetMapping("/dispense-queue")
    @Operation(operationId = "listDispenseQueue", summary = "Prescriptions signed at the working branch on a day (India time), with what has been given")
    List<RxToDispense> queue(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate day) { CurrentUser u = user(); return dispensing.queue(u, branch.current(u), day); }

    @GetMapping("/dispense-queue/{prescriptionId}")
    @Operation(operationId = "getRxToDispense", summary = "One prescription's newest signed version, for dispensing")
    RxToDispense one(@PathVariable UUID prescriptionId) { CurrentUser u = user(); return dispensing.forPrescription(u, branch.current(u), prescriptionId); }

    @PostMapping(value = "/dispensations", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "dispense", summary = "Give medicines (DISPENSE): against a prescription's newest version, or without one for unscheduled items")
    ResponseEntity<Dispensation> dispense(@Valid @RequestBody DispenseInput in) { CurrentUser u = user(); return ResponseEntity.status(201).body(dispensing.dispense(u, branch.current(u), in)); }

    @GetMapping("/dispensations")
    @Operation(operationId = "listDispensations", summary = "Recent dispensations at the working branch, or one prescription's")
    List<Dispensation> recent(@RequestParam(required = false) UUID prescriptionId) { CurrentUser u = user(); return dispensing.recent(u, branch.current(u), prescriptionId); }

    @GetMapping("/dispense-alerts")
    @Operation(operationId = "listDispenseAlerts", summary = "EC-19: prescriptions changed after they were dispensed, not yet checked")
    List<Alert> alerts() { CurrentUser u = user(); return dispensing.alerts(u, branch.current(u)); }

    @PostMapping(value = "/dispense-alerts/{id}/resolve", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "resolveDispenseAlert", summary = "Mark a changed prescription as checked, with what was done")
    ResponseEntity<Void> resolve(@PathVariable UUID id, @Valid @RequestBody ResolveAlert in) { CurrentUser u = user(); dispensing.resolveAlert(u, branch.current(u), id, in); return ResponseEntity.noContent().build(); }

    @GetMapping("/h1-register")
    @Operation(operationId = "listH1Register", summary = "Schedule H1 register entries between two dates (India time)")
    List<H1Row> h1(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from, @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        CurrentUser u = user(); return dispensing.h1Register(u, branch.current(u), from, to);
    }

    @GetMapping(value = "/h1-register/print", produces = MediaType.TEXT_HTML_VALUE)
    @Operation(operationId = "printH1Register", summary = "The Schedule H1 register as a page to print")
    ResponseEntity<String> h1Print(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from, @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        CurrentUser u = user();
        return ResponseEntity.ok().contentType(new MediaType("text", "html", StandardCharsets.UTF_8))
            .header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'").body(dispensing.h1RegisterPage(u, branch.current(u), from, to));
    }

    @PostMapping(value = "/stock-batches/{id}/recall", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "recallBatch", summary = "EC-24: recall a batch; its stock at every branch moves to quarantine (STOCK_ADJUST)")
    QuarantineResult recall(@PathVariable UUID id, @Valid @RequestBody RecallInput in) { CurrentUser u = user(); return dispensing.recall(u, branch.current(u), id, in); }

    @PostMapping("/stock/quarantine-expired")
    @Idempotent
    @Operation(operationId = "quarantineExpired", summary = "EC-24: move every expired batch at the working branch to quarantine (STOCK_ADJUST)")
    QuarantineResult quarantineExpired() { CurrentUser u = user(); return dispensing.quarantineExpired(u, branch.current(u)); }

    @GetMapping("/write-offs")
    @Operation(operationId = "listWriteOffs", summary = "Write-off requests at the working branch")
    List<WriteOff> writeOffs(@RequestParam(defaultValue = "false") boolean pendingOnly) { CurrentUser u = user(); return dispensing.writeOffs(u, branch.current(u), pendingOnly); }

    @PostMapping(value = "/write-offs", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "requestWriteOff", summary = "Ask to write off stock (STOCK_ADJUST); someone with STOCK_APPROVE decides")
    ResponseEntity<WriteOff> request(@Valid @RequestBody WriteOffInput in) { CurrentUser u = user(); return ResponseEntity.status(201).body(dispensing.requestWriteOff(u, branch.current(u), in)); }

    @PostMapping(value = "/write-offs/{id}/decide", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "decideWriteOff", summary = "Approve (stock goes out) or reject a write-off (STOCK_APPROVE, not the person who asked)")
    WriteOff decide(@PathVariable UUID id, @Valid @RequestBody WriteOffDecision in) { CurrentUser u = user(); return dispensing.decide(u, branch.current(u), id, in); }
}
