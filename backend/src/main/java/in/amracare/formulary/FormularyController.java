package in.amracare.formulary;

import in.amracare.api.Idempotent;
import in.amracare.formulary.DrugDtos.*;
import in.amracare.identity.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/** DEV-031 medicine list. Formulary checks the permissions. */
@RestController
@Tag(name = "drugs", description = "The hospital's medicine list")
@RequestMapping(value = "/api/drugs", produces = MediaType.APPLICATION_JSON_VALUE)
class FormularyController {
    private final Formulary formulary;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    FormularyController(Formulary formulary, CurrentUserProvider users, WorkingBranch branch) {
        this.formulary = formulary; this.users = users; this.branch = branch;
    }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    @GetMapping
    @Operation(operationId = "searchDrugs", summary = "Find medicines by generic name, brand or ingredient; names starting with the words first")
    List<Drug> search(@RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "false") boolean includeInactive,
                      @RequestParam(defaultValue = "20") int limit) {
        CurrentUser u = user();
        return formulary.search(u, branch.current(u), q, includeInactive, limit);
    }

    @GetMapping("/{id}")
    @Operation(operationId = "getDrug", summary = "One medicine")
    Drug get(@PathVariable UUID id) { CurrentUser u = user(); return formulary.get(u, branch.current(u), id); }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Idempotent
    @Operation(operationId = "addDrug", summary = "Add a medicine to the list (DRUG_MANAGE)")
    Drug add(@Valid @RequestBody DrugInput in) { CurrentUser u = user(); return formulary.create(u, branch.current(u), in); }

    @PutMapping(value = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "updateDrug", summary = "Change a medicine or switch it off (DRUG_MANAGE); needs the version the screen showed")
    Drug update(@PathVariable UUID id, @Valid @RequestBody DrugInput in) { CurrentUser u = user(); return formulary.update(u, branch.current(u), id, in); }

    @PostMapping("/starter")
    @Idempotent
    @Operation(operationId = "addStarterDrugs", summary = "Add AmraCare's starter list of common OPD medicines; ones already there are skipped")
    StarterResult starter() { CurrentUser u = user(); return formulary.addStarterList(u, branch.current(u)); }
}
