package in.amracare.pharmacy;

import in.amracare.identity.*;
import in.amracare.pharmacy.ReorderDtos.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/** DEV-039 reorder levels, the reorder list and stock alerts. Reordering checks the permissions. */
@RestController
@Tag(name = "reorder", description = "Reorder levels, the reorder list by supplier and stock alerts")
@RequestMapping(value = "/api", produces = MediaType.APPLICATION_JSON_VALUE)
class ReorderController {
    private final Reordering reordering;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    ReorderController(Reordering reordering, CurrentUserProvider users, WorkingBranch branch) { this.reordering = reordering; this.users = users; this.branch = branch; }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    @GetMapping("/stock/reorder-levels")
    @Operation(operationId = "listReorderLevels", summary = "Reorder levels set at the working branch")
    List<Level> levels() { CurrentUser u = user(); return reordering.levels(u, branch.current(u)); }

    @PutMapping(value = "/stock-items/{id}/reorder-level", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "setReorderLevel", summary = "Set an item's reorder level at the working branch (STOCK_ADJUST); 0 switches it off")
    Level set(@PathVariable UUID id, @Valid @RequestBody LevelInput in) { CurrentUser u = user(); return reordering.setLevel(u, branch.current(u), id, in); }

    @GetMapping("/stock/reorder-list")
    @Operation(operationId = "getReorderList", summary = "Items at or below their level, with packs to order, grouped by last supplier")
    List<ReorderGroup> list() { CurrentUser u = user(); return reordering.reorderList(u, branch.current(u)); }

    @GetMapping("/stock/alerts")
    @Operation(operationId = "getStockAlerts", summary = "Low stock, batches expiring soon and expired batches outside quarantine")
    Alerts alerts() { CurrentUser u = user(); return reordering.alerts(u, branch.current(u)); }
}
