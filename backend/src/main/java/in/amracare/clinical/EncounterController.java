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
    private final PrescriptionDocuments rxDocuments;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;
    private final in.amracare.audit.AuditLog audit;

    EncounterController(Encounters encounters, Prescriptions prescriptions, PrescriptionDocuments rxDocuments, CurrentUserProvider users,
                        WorkingBranch branch, in.amracare.audit.AuditLog audit) {
        this.audit = audit;
        this.encounters = encounters; this.prescriptions = prescriptions; this.rxDocuments = rxDocuments; this.users = users; this.branch = branch;
    }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    @PostMapping(value = "/api/encounters", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Idempotent
    @Operation(operationId = "startEncounter", summary = "Start the visit for a token (care time = now); again returns the same visit")
    Encounter start(@Valid @RequestBody StartEncounter in) { return encounters.start(user(), in); }

    @GetMapping("/api/encounters/{id}")
    @Operation(operationId = "getEncounter", summary = "A visit with its note: the newest version, the newest signed one, and every version")
    Encounter get(@PathVariable UUID id) { return read(encounters.get(user(), id)); }

    /** DEV-093 (EC-09): opening a visit is in the patient's access log. */
    private Encounter read(Encounter e) { audit.recordRead(e.patientId(), e.facilityId(), "consultation", "treatment"); return e; }

    @GetMapping("/api/encounters/by-token/{tokenId}")
    @Operation(operationId = "getEncounterByToken", summary = "The visit of a token; 404 when none was started")
    Encounter byToken(@PathVariable UUID tokenId) {
        return read(encounters.byToken(user(), tokenId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)));
    }

    @PostMapping(value = "/api/encounters/{id}/note", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "saveNote", summary = "Save the note as a new version: a draft, signed, or an amendment of a signed note")
    Encounter save(@PathVariable UUID id, @Valid @RequestBody SaveNote in) { return encounters.save(user(), id, in); }

    // DEV-031 prescriptions

    @GetMapping("/api/encounters/{id}/prescription")
    @Operation(operationId = "getPrescription", summary = "The visit's prescription with every version; 404 when none was written")
    PrescriptionDtos.Prescription prescription(@PathVariable UUID id) {
        var p = prescriptions.get(user(), id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        audit.recordRead(p.patientId(), p.facilityId(), "prescription", "treatment");
        return p;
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

    // DEV-032 the prescription as a PDF, and links sent to the patient

    @GetMapping(value = "/api/encounters/{id}/prescription/pdf", produces = MediaType.APPLICATION_PDF_VALUE)
    @Operation(operationId = "getPrescriptionPdf", summary = "A signed version (default: the one in force) as a PDF in a language (default: the patient's)")
    org.springframework.http.ResponseEntity<byte[]> pdf(@PathVariable UUID id,
            @io.swagger.v3.oas.annotations.Parameter(schema = @io.swagger.v3.oas.annotations.media.Schema(allowableValues = {"en", "mr", "hi"}))
            @RequestParam(required = false) String lang, @RequestParam(required = false) Integer version) {
        in.amracare.shared.Lang l = null;
        if (lang != null) {
            try { l = in.amracare.shared.Lang.of(lang); }
            catch (IllegalArgumentException e) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "lang must be en, mr or hi"); }
        }
        var f = rxDocuments.pdf(user(), id, l, version);
        return org.springframework.http.ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
            .header("Content-Disposition", "inline; filename=\"" + f.filename() + "\"").header("Cache-Control", "no-store").body(f.pdf());
    }

    @PostMapping("/api/encounters/{id}/prescription/send")
    @Idempotent
    @Operation(operationId = "sendPrescription", summary = "Send the patient a new 30-day link to the prescription in force, in their language")
    PrescriptionDtos.RxShare send(@PathVariable UUID id) { return rxDocuments.send(user(), id); }

    @GetMapping("/api/encounters/{id}/prescription/shares")
    @Operation(operationId = "listPrescriptionShares", summary = "Links to the prescription sent to the patient, newest first")
    List<PrescriptionDtos.RxShare> shares(@PathVariable UUID id) { return rxDocuments.shares(user(), id); }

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
        var list = encounters.forPatient(u, branch.current(u), id, limit);
        audit.recordRead(id, branch.current(u), "visits", "treatment");
        return list;
    }
}
