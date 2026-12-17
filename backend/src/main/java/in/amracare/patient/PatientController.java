package in.amracare.patient;

import in.amracare.api.Idempotent;
import in.amracare.identity.*;
import in.amracare.patient.PatientDtos.*;
import in.amracare.shared.UserError;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/**
 * DEV-022 staff endpoints. Permissions are checked at the branch the request is made at (WorkingBranch):
 * reading and searching PATIENT_READ, registering and changing PATIENT_REGISTER, merging PATIENT_MERGE.
 */
@RestController
@Tag(name = "patients", description = "Patient register: search, registration, duplicates, merging")
@RequestMapping(value = "/api/patients", produces = MediaType.APPLICATION_JSON_VALUE)
class PatientController {
    private final PatientRegistry registry;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    PatientController(PatientRegistry registry, CurrentUserProvider users, WorkingBranch branch) {
        this.registry = registry; this.users = users; this.branch = branch;
    }

    private record Caller(CurrentUser user, UUID facility) {}

    private Caller require(Permission p) {
        CurrentUser u = users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user"));
        UUID f = branch.current(u);
        Access.require(u, p, f);
        return new Caller(u, f);
    }

    @GetMapping
    @Operation(operationId = "searchPatients", summary = "Find patients by mobile number, patient number or name (any script, misspelt)")
    List<PatientSummary> search(@RequestParam String q, @RequestParam(defaultValue = "20") int limit) {
        Caller c = require(Permission.PATIENT_READ);
        return registry.search(c.user(), q, limit);
    }

    @PostMapping(value = "/duplicates", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "findPossibleDuplicates", summary = "Records that may be the same person as the one being registered (EC-02)")
    List<PatientSummary> duplicates(@Valid @RequestBody DuplicateQuery q) {
        Caller c = require(Permission.PATIENT_REGISTER);
        return registry.duplicates(c.user(), q);
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Idempotent
    @Operation(operationId = "registerPatient", summary = "Register a patient (also unknown emergency patients and newborns)")
    PatientDetail register(@Valid @RequestBody NewPatient in) {
        Caller c = require(Permission.PATIENT_REGISTER);
        return registry.register(c.user(), c.facility(), in);
    }

    @GetMapping("/{id}")
    @Operation(operationId = "getPatient", summary = "One patient record")
    PatientDetail get(@PathVariable UUID id) {
        Caller c = require(Permission.PATIENT_READ);
        return registry.get(c.user(), id).orElseThrow(() -> new UserError("patient-not-found", "That patient record was not found."));
    }

    @PutMapping(value = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "updatePatient", summary = "Change a patient's details, or identify an unknown patient")
    PatientDetail update(@PathVariable UUID id, @Valid @RequestBody PatientUpdate in) {
        Caller c = require(Permission.PATIENT_REGISTER);
        return registry.update(c.user(), c.facility(), id, in);
    }

    @PostMapping(value = "/{id}/merge", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "mergePatient", summary = "Mark this record as the same person as another (reversible)")
    PatientDetail merge(@PathVariable UUID id, @Valid @RequestBody MergeRequest in) {
        Caller c = require(Permission.PATIENT_MERGE);
        return registry.merge(c.user(), c.facility(), id, in);
    }

    @PostMapping(value = "/{id}/unmerge", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "unmergePatient", summary = "Undo a merge")
    PatientDetail unmerge(@PathVariable UUID id, @Valid @RequestBody UnmergeRequest in) {
        Caller c = require(Permission.PATIENT_MERGE);
        return registry.unmerge(c.user(), c.facility(), id, in);
    }
}
