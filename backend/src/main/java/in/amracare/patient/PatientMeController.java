package in.amracare.patient;

import io.swagger.v3.oas.annotations.Operation;
import in.amracare.identity.PatientClaims;
import in.amracare.identity.PatientUser;
import in.amracare.identity.TokenClaims;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** The patient app's first call after login (DEV-015; records per phone since DEV-022). Only patient-app tokens are accepted (PatientClaims). */
@RestController
class PatientMeController {
    private final PatientRecords records;
    PatientMeController(PatientRecords records) { this.records = records; }

    @GetMapping(value = "/api/patient/me", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "getPatientMe", summary = "The signed-in patient and the profiles they can open")
    PatientMeResponse me() {
        if (!(SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken jwt))
            throw new TokenClaims.InvalidToken("no signed-in patient");
        PatientUser u = PatientClaims.toPatient(jwt.getToken().getClaims());
        return PatientMeResponse.of(u, records.forVerifiedPhone(u.phone()));
    }
}
