package in.amracare.pharmacy;

import in.amracare.api.Idempotent;
import in.amracare.identity.*;
import in.amracare.pharmacy.LedgerDtos.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/** DEV-036 stock balances and movements. StockLedger checks the permissions. */
@RestController
@Tag(name = "stock-ledger", description = "Stock balances, movements, issues and pending emergency issues")
@RequestMapping(value = "/api/stock", produces = MediaType.APPLICATION_JSON_VALUE)
class LedgerController {
    private final StockLedger ledger;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    LedgerController(StockLedger ledger, CurrentUserProvider users, WorkingBranch branch) { this.ledger = ledger; this.users = users; this.branch = branch; }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    @GetMapping("/balances")
    @Operation(operationId = "listStockBalances", summary = "Balances at the working branch by item, location and batch")
    List<Balance> balances(@RequestParam(required = false) UUID itemId, @RequestParam(required = false) UUID locationId,
                           @RequestParam(defaultValue = "false") boolean includeEmpty) { CurrentUser u = user(); return ledger.balances(u, branch.current(u), itemId, locationId, includeEmpty); }

    @GetMapping("/available")
    @Operation(operationId = "listAvailableStock", summary = "Batches of an item that can be taken now at a location, soonest expiry first (EC-23)")
    List<Balance> available(@RequestParam UUID itemId, @RequestParam UUID locationId) { CurrentUser u = user(); return ledger.available(u, branch.current(u), itemId, locationId); }

    @GetMapping("/movements")
    @Operation(operationId = "listStockMovements", summary = "An item's movements at the working branch, newest first")
    List<Movement> movements(@RequestParam UUID itemId, @RequestParam(defaultValue = "50") int limit) { CurrentUser u = user(); return ledger.history(u, branch.current(u), itemId, limit); }

    @GetMapping("/pending")
    @Operation(operationId = "listPendingIssues", summary = "Emergency issues waiting for stock (EC-30)")
    List<Pending> pending(@RequestParam(defaultValue = "false") boolean includeSettled) { CurrentUser u = user(); return ledger.pending(u, branch.current(u), includeSettled); }

    @PostMapping(value = "/receive", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "receiveStock", summary = "Stock in without a purchase, e.g. opening stock (STOCK_ADJUST)")
    StockResult receive(@Valid @RequestBody ReceiveStock in) { CurrentUser u = user(); return ledger.receive(u, branch.current(u), in); }

    @PostMapping(value = "/issue", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "issueStock", summary = "Take stock out of a location: one batch, or the soonest-expiring first (DISPENSE or STOCK_ADJUST)")
    StockResult issue(@Valid @RequestBody IssueStock in) { CurrentUser u = user(); return ledger.issue(u, branch.current(u), in); }

    @PostMapping(value = "/adjust", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "adjustStock", summary = "Correct a balance up or down with a reason (STOCK_ADJUST)")
    StockResult adjust(@Valid @RequestBody AdjustStock in) { CurrentUser u = user(); return ledger.adjust(u, branch.current(u), in); }

    @PostMapping(value = "/transfer", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "transferStock", summary = "Move a batch between two locations of the branch (STOCK_ADJUST)")
    StockResult transfer(@Valid @RequestBody TransferStock in) { CurrentUser u = user(); return ledger.transfer(u, branch.current(u), in); }

    @PostMapping(value = "/emergency-issue", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "emergencyIssue", summary = "A ward's urgent need: issue what is in stock and flag the rest as pending (BED_MANAGE or STOCK_ADJUST)")
    StockResult emergency(@Valid @RequestBody EmergencyIssue in) { CurrentUser u = user(); return ledger.emergencyIssue(u, branch.current(u), in); }
}
