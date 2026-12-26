package in.amracare.claims;

import in.amracare.api.Idempotent;
import in.amracare.claims.ClaimDtos.*;
import in.amracare.identity.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/** DEV-060 payers and a stay's pre-authorisation. Preauths checks the permissions. */
@RestController
@Tag(name = "claims", description = "Payers, pre-authorisation and claims")
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
class ClaimController {
    private final Preauths preauths;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    ClaimController(Preauths preauths, CurrentUserProvider users, WorkingBranch branch) { this.preauths = preauths; this.users = users; this.branch = branch; }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    @GetMapping("/api/payers")
    @Operation(operationId = "listPayers", summary = "The hospital's payers: insurers, TPAs, schemes and companies")
    List<Payer> payers() { CurrentUser u = user(); return preauths.payers(u, branch.current(u)); }

    @PostMapping(value = "/api/payers", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "addPayer", summary = "Set up a payer (CLAIM_MANAGE)")
    Payer add(@Valid @RequestBody NewPayer in) { CurrentUser u = user(); return preauths.addPayer(u, branch.current(u), in); }

    @PostMapping(value = "/api/payers/{payerId}/active", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "setPayerActive", summary = "Turn a payer on or off (CLAIM_MANAGE)")
    Payer active(@PathVariable UUID payerId, @Valid @RequestBody PayerActive in) { CurrentUser u = user(); return preauths.setActive(u, branch.current(u), payerId, in); }

    @GetMapping("/api/admissions/{admissionId}/preauth")
    @Operation(operationId = "getPreauth", summary = "The stay's pre-authorisation; 204 if it has none")
    ResponseEntity<Preauth> get(@PathVariable UUID admissionId) {
        CurrentUser u = user();
        return preauths.get(u, branch.current(u), admissionId).map(ResponseEntity::ok).orElse(ResponseEntity.noContent().build());
    }

    @PostMapping(value = "/api/admissions/{admissionId}/preauth", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "startPreauth", summary = "Start the stay's pre-authorisation with a payer (CLAIM_MANAGE)")
    Preauth start(@PathVariable UUID admissionId, @Valid @RequestBody NewPreauth in) { CurrentUser u = user(); return preauths.start(u, branch.current(u), admissionId, in); }

    @PostMapping(value = "/api/admissions/{admissionId}/preauth/decisions", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "recordPreauthDecision", summary = "Record the payer's answer: approval (or enhancement) or rejection (CLAIM_MANAGE)")
    Preauth decide(@PathVariable UUID admissionId, @Valid @RequestBody NewDecision in) { CurrentUser u = user(); return preauths.decide(u, branch.current(u), admissionId, in); }
}
