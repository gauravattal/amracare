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
    private final Coverages coverages;
    private final Checklists checklists;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    ClaimController(Preauths preauths, Coverages coverages, Checklists checklists, CurrentUserProvider users, WorkingBranch branch) {
        this.preauths = preauths; this.coverages = coverages; this.checklists = checklists; this.users = users; this.branch = branch;
    }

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

    // ---------------------------------------------------------------- DEV-070 plans and coverage

    @GetMapping("/api/payers/{payerId}/plans")
    @Operation(operationId = "listPayerPlans", summary = "A payer's plans")
    List<Plan> plans(@PathVariable UUID payerId) { CurrentUser u = user(); return coverages.plans(u, branch.current(u), payerId); }

    @PostMapping(value = "/api/payers/{payerId}/plans", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "addPayerPlan", summary = "Add a plan to a payer (CLAIM_MANAGE)")
    Plan addPlan(@PathVariable UUID payerId, @Valid @RequestBody NewPlan in) { CurrentUser u = user(); return coverages.addPlan(u, branch.current(u), payerId, in); }

    @PostMapping(value = "/api/payer-plans/{planId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "changePayerPlan", summary = "Turn a plan on or off, or change its limits (CLAIM_MANAGE)")
    Plan changePlan(@PathVariable UUID planId, @Valid @RequestBody PlanChange in) { CurrentUser u = user(); return coverages.changePlan(u, branch.current(u), planId, in); }

    @GetMapping("/api/patients/{patientId}/coverage")
    @Operation(operationId = "listPatientCoverage", summary = "The patient's insurance, scheme and company cover (ended ones with all=true)")
    List<Coverage> coverage(@PathVariable UUID patientId, @RequestParam(defaultValue = "false") boolean all) {
        CurrentUser u = user(); return coverages.forPatient(u, branch.current(u), patientId, all);
    }

    @PostMapping(value = "/api/patients/{patientId}/coverage", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "addPatientCoverage", summary = "Add a cover to the patient's record (PATIENT_REGISTER or CLAIM_MANAGE)")
    Coverage addCoverage(@PathVariable UUID patientId, @Valid @RequestBody NewCoverage in) { CurrentUser u = user(); return coverages.add(u, branch.current(u), patientId, in); }

    @PostMapping(value = "/api/patients/{patientId}/coverage/{coverageId}/end", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "endPatientCoverage", summary = "End a cover (lapsed or entered wrongly), with a reason")
    Coverage endCoverage(@PathVariable UUID patientId, @PathVariable UUID coverageId, @Valid @RequestBody EndCoverage in) {
        CurrentUser u = user(); return coverages.end(u, branch.current(u), patientId, coverageId, in);
    }

    // ---------------------------------------------------------------- DEV-071 workflow and checklist

    @PostMapping(value = "/api/admissions/{admissionId}/preauth/documents/{documentId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "tickPreauthDocument", summary = "Mark a paper on the stay's checklist ready, or not ready after all (CLAIM_MANAGE)")
    Preauth tick(@PathVariable UUID admissionId, @PathVariable UUID documentId, @Valid @RequestBody DocumentTick in) {
        CurrentUser u = user(); return preauths.tick(u, branch.current(u), admissionId, documentId, in);
    }

    @PostMapping(value = "/api/admissions/{admissionId}/preauth/documents", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "addPreauthDocument", summary = "Add a paper the payer asked for to the stay's checklist (CLAIM_MANAGE)")
    Preauth addDocument(@PathVariable UUID admissionId, @Valid @RequestBody NewDocument in) {
        CurrentUser u = user(); return preauths.addDocument(u, branch.current(u), admissionId, in);
    }

    @PostMapping(value = "/api/admissions/{admissionId}/preauth/requests", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "sendPreauthRequest", summary = "Send a request to the payer: the first, an enhancement or a reconsideration (CLAIM_MANAGE)")
    Preauth request(@PathVariable UUID admissionId, @Valid @RequestBody NewRequest in) { CurrentUser u = user(); return preauths.request(u, branch.current(u), admissionId, in); }

    @GetMapping("/api/preauth-checklist")
    @Operation(operationId = "listPreauthChecklist", summary = "The hospital's pre-authorisation papers (the standard ones until it adds its own)")
    List<DocumentItem> checklist() { CurrentUser u = user(); return checklists.items(u, branch.current(u)); }

    @PostMapping(value = "/api/preauth-checklist", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "addPreauthChecklistItem", summary = "Add a paper, for every payer or one (CLAIM_MANAGE)")
    List<DocumentItem> addItem(@Valid @RequestBody NewDocumentItem in) { CurrentUser u = user(); return checklists.add(u, branch.current(u), in); }

    @PostMapping(value = "/api/preauth-checklist/{itemId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "changePreauthChecklistItem", summary = "Turn a paper on or off, or make it required or not (CLAIM_MANAGE)")
    List<DocumentItem> changeItem(@PathVariable UUID itemId, @Valid @RequestBody DocumentItemChange in) {
        CurrentUser u = user(); return checklists.change(u, branch.current(u), itemId, in);
    }
}
