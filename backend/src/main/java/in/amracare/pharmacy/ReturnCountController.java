package in.amracare.pharmacy;

import in.amracare.api.Idempotent;
import in.amracare.identity.*;
import in.amracare.pharmacy.ReturnCountDtos.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

/** DEV-038 returns with credit notes and stock counts. Returns and StockCounts check the permissions. */
@RestController
@Tag(name = "returns-counts", description = "Returns of dispensed medicines with credit notes, and stock counts")
@RequestMapping(value = "/api", produces = MediaType.APPLICATION_JSON_VALUE)
class ReturnCountController {
    private final Returns returns;
    private final StockCounts counts;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    ReturnCountController(Returns returns, StockCounts counts, CurrentUserProvider users, WorkingBranch branch) {
        this.returns = returns; this.counts = counts; this.users = users; this.branch = branch;
    }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    @GetMapping("/pharmacy-setting")
    @Operation(operationId = "getPharmacySetting", summary = "The hospital's pharmacy settings (return window)")
    PharmacySetting setting() { CurrentUser u = user(); return returns.setting(u, branch.current(u)); }

    @PutMapping(value = "/pharmacy-setting", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "setPharmacySetting", summary = "Change the return window (SETTINGS_MANAGE)")
    PharmacySetting setSetting(@Valid @RequestBody PharmacySetting in) { CurrentUser u = user(); return returns.setSetting(u, branch.current(u), in); }

    @GetMapping("/dispense-returns/returnable")
    @Operation(operationId = "getReturnable", summary = "What may be given back for a dispensing (ref: its id or number, e.g. DSP/26-27/000012)")
    Returnable returnable(@RequestParam String ref) { CurrentUser u = user(); return returns.returnable(u, branch.current(u), ref); }

    @PostMapping(value = "/dispense-returns", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "returnMedicines", summary = "EC-28: take back sealed packs within the window into their batch, with a credit note (DISPENSE)")
    ResponseEntity<CreditNote> giveBack(@Valid @RequestBody ReturnInput in) { CurrentUser u = user(); return ResponseEntity.status(201).body(returns.giveBack(u, branch.current(u), in)); }

    @GetMapping("/dispense-returns")
    @Operation(operationId = "listCreditNotes", summary = "Recent returns (credit notes) at the working branch, or one dispensing's")
    List<CreditNote> list(@RequestParam(required = false) UUID dispensationId) { CurrentUser u = user(); return returns.returns(u, branch.current(u), dispensationId); }

    @GetMapping(value = "/dispense-returns/{id}/credit-note", produces = MediaType.TEXT_HTML_VALUE)
    @Operation(operationId = "printCreditNote", summary = "The credit note as a page to print")
    ResponseEntity<String> page(@PathVariable UUID id) {
        CurrentUser u = user();
        return ResponseEntity.ok().contentType(new MediaType("text", "html", StandardCharsets.UTF_8))
            .header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'").body(returns.creditNotePage(u, branch.current(u), id));
    }

    @GetMapping("/stock-counts")
    @Operation(operationId = "listStockCounts", summary = "Stock counts at the working branch, open ones first")
    List<StockCount> counts() { CurrentUser u = user(); return counts.counts(u, branch.current(u)); }

    @GetMapping("/stock-counts/{id}")
    @Operation(operationId = "getStockCount", summary = "One stock count (expected numbers hidden while it is open)")
    StockCount count(@PathVariable UUID id) { CurrentUser u = user(); return counts.get(u, branch.current(u), id); }

    @PostMapping(value = "/stock-counts", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "startStockCount", summary = "EC-29: start counting a location; it is frozen until the count ends (STOCK_ADJUST)")
    ResponseEntity<StockCount> start(@Valid @RequestBody StartCount in) { CurrentUser u = user(); return ResponseEntity.status(201).body(counts.start(u, branch.current(u), in)); }

    @PutMapping(value = "/stock-counts/{id}/entries", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "recordStockCount", summary = "Enter counted units for lines, or for batches found that were not listed")
    StockCount record(@PathVariable UUID id, @Valid @RequestBody CountEntries in) { CurrentUser u = user(); return counts.record(u, branch.current(u), id, in); }

    @PostMapping(value = "/stock-counts/{id}/submit", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "submitStockCount", summary = "Finish counting; the differences wait for approval")
    StockCount submit(@PathVariable UUID id, @Valid @RequestBody CountVersion in) { CurrentUser u = user(); return counts.submit(u, branch.current(u), id, in); }

    @PostMapping(value = "/stock-counts/{id}/decide", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "decideStockCount", summary = "Approve (stock is adjusted) or reject the differences (STOCK_APPROVE, not the person who started it)")
    StockCount decide(@PathVariable UUID id, @Valid @RequestBody CountDecision in) { CurrentUser u = user(); return counts.decide(u, branch.current(u), id, in); }

    @PostMapping(value = "/stock-counts/{id}/cancel", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "cancelStockCount", summary = "Cancel a count; nothing changes and the location is free again (STOCK_ADJUST)")
    StockCount cancel(@PathVariable UUID id, @Valid @RequestBody CountVersion in) { CurrentUser u = user(); return counts.cancel(u, branch.current(u), id, in); }
}
