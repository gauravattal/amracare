package in.amracare.clinical;

import in.amracare.api.Idempotent;
import in.amracare.clinical.VitalsDtos.*;
import in.amracare.identity.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/** DEV-029: triage vitals. Vitals checks VITALS_WRITE (record, void) or PATIENT_READ_CLINICAL (read) at the branch. */
@RestController
@Tag(name = "vitals", description = "Triage vitals with out-of-range flags")
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
class VitalsController {
    private final Vitals vitals;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    private final in.amracare.audit.AuditLog audit;

    VitalsController(Vitals vitals, CurrentUserProvider users, WorkingBranch branch, in.amracare.audit.AuditLog audit) {
        this.audit = audit;
        this.vitals = vitals; this.users = users; this.branch = branch;
    }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    @GetMapping("/api/triage")
    @Operation(operationId = "getTriage", summary = "A session's patients (with the doctor, waiting, missed turns) with each visit's newest vitals and flags")
    TriageView triage(@RequestParam String sessionKey) { return vitals.triage(user(), sessionKey); }

    @PostMapping(value = "/api/vitals", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Idempotent
    @Operation(operationId = "recordVitals", summary = "Record vitals; each value is flagged against the usual range for the patient's age")
    Reading record(@Valid @RequestBody NewVitals in) {
        CurrentUser u = user();
        return vitals.record(u, branch.current(u), in);
    }

    @PostMapping(value = "/api/vitals/{id}/void", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "voidVitals", summary = "Mark a reading as entered in error (it stays in the history)")
    Reading voidReading(@PathVariable UUID id, @Valid @RequestBody VoidVitals in) { return vitals.voidReading(user(), id, in); }

    @GetMapping("/api/patients/{id}/vitals")
    @Operation(operationId = "listPatientVitals", summary = "A patient's readings, newest first, entered-in-error ones marked")
    List<Reading> history(@PathVariable UUID id, @RequestParam(defaultValue = "20") int limit) {
        CurrentUser u = user();
        var list = vitals.history(u, branch.current(u), id, limit);
        audit.recordRead(id, branch.current(u), "vitals", "treatment");   // DEV-093 (EC-09)
        return list;
    }
}
