package in.amracare.ipd;

import in.amracare.api.Idempotent;
import in.amracare.identity.*;
import in.amracare.ipd.FinalBillDtos.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/** DEV-060 a stay's final bill and its payer and patient split. FinalBills checks the permissions (BILL_CREATE). */
@RestController
@Tag(name = "ipd", description = "Wards, beds, admissions and discharge")
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
class FinalBillController {
    private final FinalBills finalBills;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    FinalBillController(FinalBills finalBills, CurrentUserProvider users, WorkingBranch branch) { this.finalBills = finalBills; this.users = users; this.branch = branch; }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    @GetMapping("/api/final-bills/waiting")
    @Operation(operationId = "listFinalBillsWaiting", summary = "Discharged stays whose final bill is not finalised yet (BILL_CREATE)")
    java.util.List<Pending> waiting() { CurrentUser u = user(); return finalBills.waiting(u, branch.current(u)); }

    @GetMapping("/api/admissions/{admissionId}/final-bill")
    @Operation(operationId = "getStayFinalBill", summary = "The stay's final bill and its payer and patient split")
    FinalBill get(@PathVariable UUID admissionId) { CurrentUser u = user(); return finalBills.get(u, branch.current(u), admissionId); }

    @PostMapping("/api/admissions/{admissionId}/final-bill")
    @Idempotent
    @Operation(operationId = "makeStayFinalBill", summary = "Make the draft final bill from the stay's charges after discharge, or refresh its stay lines")
    FinalBill draft(@PathVariable UUID admissionId) { CurrentUser u = user(); return finalBills.draft(u, branch.current(u), admissionId); }

    @PostMapping(value = "/api/admissions/{admissionId}/final-bill/lines/{lineId}/patient-only", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "setFinalBillPatientOnly", summary = "Mark a draft line as the patient's alone, or clear the mark")
    FinalBill patientOnly(@PathVariable UUID admissionId, @PathVariable UUID lineId, @Valid @RequestBody PatientOnly in) {
        CurrentUser u = user(); return finalBills.patientOnly(u, branch.current(u), admissionId, lineId, in);
    }

    @PostMapping(value = "/api/admissions/{admissionId}/final-bill/finalise", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "finaliseStayFinalBill", summary = "Finalise: number the bill, write the payer's share, spend the deposits on the patient's share")
    FinalBill finalise(@PathVariable UUID admissionId, @Valid @RequestBody Finalise in) { CurrentUser u = user(); return finalBills.finalise(u, branch.current(u), admissionId, in); }
}
