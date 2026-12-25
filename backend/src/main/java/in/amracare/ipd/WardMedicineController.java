package in.amracare.ipd;

import in.amracare.api.Idempotent;
import in.amracare.identity.*;
import in.amracare.ipd.WardMedicineDtos.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.UUID;

/** DEV-053 ward medicine orders and the medicine round. WardMedicines checks the permissions. */
@RestController
@Tag(name = "ipd", description = "Wards, beds, admissions and discharge")
@RequestMapping(value = "/api/admissions/{admissionId}/medicines", produces = MediaType.APPLICATION_JSON_VALUE)
class WardMedicineController {
    private final WardMedicines meds;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    WardMedicineController(WardMedicines meds, CurrentUserProvider users, WorkingBranch branch) { this.meds = meds; this.users = users; this.branch = branch; }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    @GetMapping
    @Operation(operationId = "getMedicineRound", summary = "One patient's medicine round for a day (IST): orders, dose times and what was recorded (PATIENT_READ_CLINICAL)")
    MedicineRound round(@PathVariable UUID admissionId, @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate day) {
        CurrentUser u = user(); return meds.round(u, branch.current(u), admissionId, day);
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "orderWardMedicine", summary = "Order a medicine for an admitted patient (PRESCRIPTION_WRITE)")
    MedicineRound order(@PathVariable UUID admissionId, @Valid @RequestBody NewOrder in) { CurrentUser u = user(); return meds.order(u, branch.current(u), admissionId, in); }

    @PostMapping(value = "/{orderId}/stop", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "stopWardMedicine", summary = "Stop a medicine order, with the reason (PRESCRIPTION_WRITE)")
    MedicineRound stop(@PathVariable UUID admissionId, @PathVariable UUID orderId, @Valid @RequestBody StopOrder in) {
        CurrentUser u = user(); return meds.stop(u, branch.current(u), admissionId, orderId, in);
    }

    @PostMapping(value = "/{orderId}/doses", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "recordDose", summary = "Record a dose on the round; giving one needs this patient's wristband scanned or a reason (BED_MANAGE and PATIENT_READ_CLINICAL)")
    MedicineRound dose(@PathVariable UUID admissionId, @PathVariable UUID orderId, @Valid @RequestBody NewDose in) {
        CurrentUser u = user(); return meds.recordDose(u, branch.current(u), admissionId, orderId, in);
    }
}
