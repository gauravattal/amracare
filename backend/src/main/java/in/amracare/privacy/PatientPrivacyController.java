package in.amracare.privacy;

import in.amracare.identity.PatientClaims;
import in.amracare.identity.PatientUser;
import in.amracare.identity.TokenClaims;
import in.amracare.privacy.PrivacyDtos.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/** DEV-045: privacy in the patient app. Only patient-app tokens; the phone comes from the verified token, never the request. */
@RestController
@Tag(name = "patient-privacy", description = "The patient's notice, consents and data-rights requests in every hospital")
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
class PatientPrivacyController {
    private final Privacy privacy;
    PatientPrivacyController(Privacy privacy) { this.privacy = privacy; }

    private static String phone() {
        if (!(SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken jwt))
            throw new TokenClaims.InvalidToken("no signed-in patient");
        PatientUser u = PatientClaims.toPatient(jwt.getToken().getClaims());
        return u.phone();
    }

    @GetMapping("/api/patient/privacy")
    @Operation(operationId = "getMyPrivacy", summary = "For each record the phone may open: the hospital's notice in the patient's language, consents and requests")
    List<AppPrivacy> mine() { return privacy.appPrivacy(phone()); }

    @PostMapping(value = "/api/patient/privacy/{patientId}/consents", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "changeMyConsent", summary = "Give or withdraw consent to service messages or offers")
    AppPrivacy consent(@PathVariable UUID patientId, @Valid @RequestBody AppConsent in) { return privacy.appConsent(phone(), patientId, in); }

    @PostMapping(value = "/api/patient/privacy/{patientId}/requests", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "newMyDataRequest", summary = "Ask for a summary, a correction, erasure, a nominee, or make a complaint; answered within 90 days")
    DataRequest request(@PathVariable UUID patientId, @Valid @RequestBody AppRequest in) { return privacy.appRequest(phone(), patientId, in); }
}
