package in.amracare.refill;

import in.amracare.api.Idempotent;
import in.amracare.identity.*;
import in.amracare.refill.RefillDtos.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/** DEV-091: refills for doctors and the pharmacy. */
@RestController
@Tag(name = "refills")
class RefillController {
    private final Refills refills;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;
    RefillController(Refills refills, CurrentUserProvider users, WorkingBranch branch) { this.refills = refills; this.users = users; this.branch = branch; }
    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    @GetMapping(value = "/api/refills", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "listRefills", summary = "Refills at the working branch in one state: REQUESTED for doctors, APPROVED and READY for the pharmacy")
    List<Refill> list(@RequestParam State state) { CurrentUser u = user(); return refills.list(u, branch.current(u), state); }

    @PostMapping(value = "/api/refills/{id}/approve", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "approveRefill", summary = "A doctor approves; the pharmacy can prepare it; the patient is told")
    Refill approve(@PathVariable UUID id, @Valid @RequestBody Decision in) { CurrentUser u = user(); return refills.approve(u, branch.current(u), id, in); }

    @PostMapping(value = "/api/refills/{id}/decline", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "declineRefill", summary = "A doctor declines, with the reason the patient is told")
    Refill decline(@PathVariable UUID id, @Valid @RequestBody Decline in) { CurrentUser u = user(); return refills.decline(u, branch.current(u), id, in); }

    @PostMapping(value = "/api/refills/{id}/ready", produces = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "refillReady", summary = "The pharmacy has prepared it; the patient is told to collect")
    Refill ready(@PathVariable UUID id) { CurrentUser u = user(); return refills.ready(u, branch.current(u), id); }

    @PostMapping(value = "/api/refills/{id}/collected", produces = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "refillCollected", summary = "The patient has collected it")
    Refill collected(@PathVariable UUID id) { CurrentUser u = user(); return refills.collected(u, branch.current(u), id); }
}
