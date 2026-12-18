package in.amracare.clinical;

import in.amracare.api.Idempotent;
import in.amracare.clinical.EncounterDtos.*;
import in.amracare.identity.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

/** DEV-030: OPD encounters and clinical notes. Encounters checks CONSULT_WRITE (write) or PATIENT_READ_CLINICAL (read). */
@RestController
@Tag(name = "encounters", description = "OPD visits and versioned clinical notes")
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
class EncounterController {
    private final Encounters encounters;
    private final Prescriptions prescriptions;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    EncounterController(Encounters encounters, Prescriptions prescriptions, CurrentUserProvider users, WorkingBranch branch) {
        this.encounters = encounters; this.prescriptions = prescriptions; this.users = users; this.branch = branch;
    }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    @PostMapping(value = "/api/encounters", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Idempotent
    @Operation(operationId = "startEncounter", summary = "Start the visit for a token (care time = now); again returns the same visit")
    Encounter start(@Valid @RequestBody StartEncounter in) { return encounters.start(user(), in); }

    @GetMapping("/api/encounters/{id}")
    @Operation(operationId = "getEncounter", summary = "A visit with its note: the newest version, the newest signed one, and every version")
    Encounter get(@PathVariable UUID id) { return encounters.get(user(), id); }

    @GetMapping("/api/encounters/by-token/{tokenId}")
    @Operation(operationId = "getEncounterByToken", summary = "The visit of a token; 404 when none was started")
    Encounter byToken(@PathVariable UUID tokenId) {
        return encounters.byToken(user(), tokenId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    @PostMapping(value = "/api/encounters/{id}/note", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "saveNote", summary = "Save the note as a new version: a draft, signed, or an amendment of a signed note")
    Encounter save(@PathVariable UUID id, @Valid @RequestBody SaveNote in) { return encounters.save(user(), id, in); }

    // DEV-031 prescriptions

    @GetMapping("/api/encounters/{id}/prescription")
    @Operation(operationId = "getPrescription", summary = "The visit's prescription with every version; 404 when none was written")
    PrescriptionDtos.Prescription prescription(@PathVariable UUID id) {
        return prescriptions.get(user(), id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    @PostMapping(value = "/api/encounters/{id}/prescription/check", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "checkPrescription", summary = "Run the safety checks (allergy, dose by weight, duplicates) on a list without saving")
    PrescriptionDtos.RxCheckResult check(@PathVariable UUID id, @Valid @RequestBody PrescriptionDtos.RxCheckRequest in) {
        return prescriptions.check(user(), id, in);
    }

    @PostMapping(value = "/api/encounters/{id}/prescription", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "savePrescription", summary = "Save the prescription as a new version: a draft, signed, or a signed revision with a reason")
    PrescriptionDtos.Prescription savePrescription(@PathVariable UUID id, @Valid @RequestBody PrescriptionDtos.SaveRx in) {
        return prescriptions.save(user(), id, in);
    }

    @GetMapping("/api/encounters/unsigned")
    @Operation(operationId = "listUnsignedEncounters", summary = "Visits at the working branch whose note is not signed yet, oldest first (EC-21)")
    List<EncounterSummary> unsigned() {
        CurrentUser u = user();
        return encounters.unsigned(u, branch.current(u));
    }

    @GetMapping("/api/patients/{id}/encounters")
    @Operation(operationId = "listPatientEncounters", summary = "A patient's visits, newest first")
    List<EncounterSummary> forPatient(@PathVariable UUID id, @RequestParam(defaultValue = "20") int limit) {
        CurrentUser u = user();
        return encounters.forPatient(u, branch.current(u), id, limit);
    }
}
