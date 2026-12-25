package in.amracare.ipd;

import in.amracare.api.Idempotent;
import in.amracare.identity.*;
import in.amracare.ipd.AdmissionDtos.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/** DEV-051 admissions and transfers. Admissions checks the permissions. */
@RestController
@Tag(name = "ipd", description = "Wards, beds, admissions and discharge")
@RequestMapping(value = "/api", produces = MediaType.APPLICATION_JSON_VALUE)
class AdmissionController {
    private final Admissions admissions;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    AdmissionController(Admissions admissions, CurrentUserProvider users, WorkingBranch branch) { this.admissions = admissions; this.users = users; this.branch = branch; }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    @GetMapping("/admissions")
    @Operation(operationId = "listAdmissions", summary = "Patients admitted at the working branch now, by ward and bed; or one patient's admissions")
    List<Admission> list(@RequestParam(required = false) UUID patientId) {
        CurrentUser u = user(); UUID b = branch.current(u);
        return patientId == null ? admissions.current(u, b) : admissions.forPatient(u, b, patientId);
    }

    @GetMapping("/admissions/{id}")
    @Operation(operationId = "getAdmission", summary = "One admission with every bed the patient has been in")
    Admission get(@PathVariable UUID id) { CurrentUser u = user(); return admissions.get(u, branch.current(u), id); }

    @PostMapping(value = "/admissions", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "admitPatient", summary = "Admit a patient to a free bed (PATIENT_REGISTER or BED_MANAGE)")
    ResponseEntity<Admission> admit(@Valid @RequestBody NewAdmission in) { CurrentUser u = user(); return ResponseEntity.status(201).body(admissions.admit(u, branch.current(u), in)); }

    @PostMapping(value = "/admissions/{id}/transfer", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "transferPatient", summary = "Move an admitted patient to another free bed; the old bed goes to cleaning (PATIENT_REGISTER or BED_MANAGE)")
    Admission transfer(@PathVariable UUID id, @Valid @RequestBody Transfer in) { CurrentUser u = user(); return admissions.transfer(u, branch.current(u), id, in); }

    @PutMapping(value = "/admissions/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "changeAdmission", summary = "Change the treating doctor or expected discharge date (BED_MANAGE, DISCHARGE_SIGN or PATIENT_REGISTER)")
    Admission change(@PathVariable UUID id, @Valid @RequestBody AdmissionChange in) { CurrentUser u = user(); return admissions.change(u, branch.current(u), id, in); }
}
