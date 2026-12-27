package in.amracare.refill;

import in.amracare.identity.PatientClaims;
import in.amracare.identity.PatientUser;
import in.amracare.identity.TokenClaims;
import in.amracare.refill.RefillDtos.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/** DEV-091: refills in the patient app. Only patient-app tokens; the phone comes from the verified token. */
@RestController
@Tag(name = "patient-refills", description = "Ask for a refill of the prescription in force and follow it")
class PatientRefillController {
    private final Refills refills;
    PatientRefillController(Refills refills) { this.refills = refills; }

    private static PatientUser patient() {
        if (!(SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken jwt))
            throw new TokenClaims.InvalidToken("no signed-in patient");
        return PatientClaims.toPatient(jwt.getToken().getClaims());
    }

    @PostMapping(value = "/api/patient/records/{patientId}/prescriptions/{prescriptionId}/refills", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "askForRefill", summary = "Ask for a refill of the prescription in force (signed in the last 6 months; one open at a time)")
    Refill ask(@PathVariable UUID patientId, @PathVariable UUID prescriptionId, @Valid @RequestBody(required = false) NewRefill in) {
        return refills.ask(patient(), patientId, prescriptionId, in);
    }

    @GetMapping(value = "/api/patient/records/{patientId}/refills", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "myRefills", summary = "The record's refills with each step, newest first")
    List<Refill> mine(@PathVariable UUID patientId) { return refills.mine(patient(), patientId); }

    @PostMapping(value = "/api/patient/records/{patientId}/refills/{refillId}/cancel", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "cancelMyRefill", summary = "Cancel a refill while it waits for a doctor")
    Refill cancel(@PathVariable UUID patientId, @PathVariable UUID refillId) { return refills.cancel(patient(), patientId, refillId); }
}
