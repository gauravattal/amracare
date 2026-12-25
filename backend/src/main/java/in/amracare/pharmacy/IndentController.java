package in.amracare.pharmacy;

import in.amracare.api.Idempotent;
import in.amracare.identity.*;
import in.amracare.pharmacy.IndentDtos.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/** DEV-055 ward sub-store par levels and indents. Indents checks the permissions. */
@RestController
@Tag(name = "indents", description = "Ward store par levels and indents")
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
class IndentController {
    private final Indents indents;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    IndentController(Indents indents, CurrentUserProvider users, WorkingBranch branch) { this.indents = indents; this.users = users; this.branch = branch; }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    @GetMapping("/api/par-levels")
    @Operation(operationId = "listParLevels", summary = "Ward store par levels at the working branch, with usable stock now (STOCK_READ, BED_MANAGE, STOCK_ADJUST or DRUG_MANAGE)")
    List<Par> pars(@RequestParam(required = false) UUID locationId) { CurrentUser u = user(); return indents.pars(u, branch.current(u), locationId); }

    @PutMapping(value = "/api/par-levels", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "setParLevel", summary = "Set an item's par level in a ward store; an item already below goes on the indent at once (STOCK_ADJUST or DRUG_MANAGE)")
    Par setPar(@Valid @RequestBody ParInput in) { CurrentUser u = user(); return indents.setPar(u, branch.current(u), in); }

    @GetMapping("/api/indents")
    @Operation(operationId = "listIndents", summary = "Indents at the working branch, newest first; open ones unless a status is given")
    List<Indent> list(@RequestParam(required = false) Status status) { CurrentUser u = user(); return indents.list(u, branch.current(u), status); }

    @GetMapping("/api/indents/{id}")
    @Operation(operationId = "getIndent", summary = "One indent")
    Indent get(@PathVariable UUID id) { CurrentUser u = user(); return indents.get(u, branch.current(u), id); }

    @PostMapping(value = "/api/indents/requests", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "requestIndent", summary = "Ask for more of an item for a ward store: it goes on the store's open indent (BED_MANAGE or STOCK_ADJUST)")
    Indent request(@Valid @RequestBody Request in) { CurrentUser u = user(); return indents.request(u, branch.current(u), in); }

    @PostMapping(value = "/api/indents/{id}/issue", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "issueIndent", summary = "Give what an indent asks for (or less): the stock moves to the ward store and the indent closes (STOCK_ADJUST)")
    Indent issue(@PathVariable UUID id, @Valid @RequestBody Issue in) { CurrentUser u = user(); return indents.issue(u, branch.current(u), id, in); }

    @PostMapping(value = "/api/indents/{id}/cancel", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "cancelIndent", summary = "Cancel an open indent, with a note (STOCK_ADJUST)")
    Indent cancel(@PathVariable UUID id, @Valid @RequestBody Cancel in) { CurrentUser u = user(); return indents.cancel(u, branch.current(u), id, in); }
}
