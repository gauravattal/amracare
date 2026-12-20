package in.amracare.privacy;

import in.amracare.api.Idempotent;
import in.amracare.identity.*;
import in.amracare.privacy.PrivacyDtos.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

/** DEV-045: privacy at the hospital (staff). Privacy checks the permissions. */
@RestController
@Tag(name = "privacy", description = "DPDP: the privacy notice, consent by purpose and data-rights requests")
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
class PrivacyController {
    private final Privacy privacy;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    PrivacyController(Privacy privacy, CurrentUserProvider users, WorkingBranch branch) { this.privacy = privacy; this.users = users; this.branch = branch; }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    static ResponseEntity<String> page(String html) {
        return ResponseEntity.ok().contentType(new MediaType("text", "html", StandardCharsets.UTF_8))
            .header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'").body(html);
    }

    @GetMapping("/api/privacy/settings")
    @Operation(operationId = "getPrivacySettings", summary = "The grievance officer, retention periods and service providers (PRIVACY_MANAGE); 204 before the first save")
    ResponseEntity<PrivacySettings> settings() {
        CurrentUser u = user();
        return privacy.settings(u, branch.current(u)).map(ResponseEntity::ok).orElse(ResponseEntity.noContent().build());
    }

    @PutMapping(value = "/api/privacy/settings", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "savePrivacySettings", summary = "Save the privacy contact and policy (PRIVACY_MANAGE)")
    PrivacySettings saveSettings(@Valid @RequestBody PrivacySettings in) { CurrentUser u = user(); return privacy.saveSettings(u, branch.current(u), in); }

    @GetMapping("/api/privacy/notice")
    @Operation(operationId = "getPrivacyNotice", summary = "The published notice in English, Marathi and Hindi, or AmraCare's template before the first (PRIVACY_MANAGE)")
    PrivacyNotice notice() { CurrentUser u = user(); return privacy.notice(u, branch.current(u)); }

    @PostMapping(value = "/api/privacy/notice", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "publishPrivacyNotice", summary = "Publish a new version of the notice in all three languages (PRIVACY_MANAGE)")
    PrivacyNotice publish(@Valid @RequestBody PublishNotice in) { CurrentUser u = user(); return privacy.publish(u, branch.current(u), in); }

    @GetMapping(value = "/api/privacy/notice/{lang}/page", produces = MediaType.TEXT_HTML_VALUE)
    @Operation(operationId = "printPrivacyNotice", summary = "The published notice in one language (en, mr, hi), to print or show the patient")
    ResponseEntity<String> noticePage(@PathVariable String lang) { CurrentUser u = user(); return page(privacy.noticePage(u, branch.current(u), lang)); }

    @GetMapping("/api/patients/{patientId}/privacy")
    @Operation(operationId = "getPatientPrivacy", summary = "The patient's consents, their history and data-rights requests")
    PatientPrivacy patient(@PathVariable UUID patientId) { CurrentUser u = user(); return privacy.patient(u, branch.current(u), patientId); }

    @PostMapping(value = "/api/patients/{patientId}/privacy/consent", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "recordPatientConsent", summary = "The notice was given in a language; record consent to care (and to offers, only if the patient said yes)")
    PatientPrivacy record(@PathVariable UUID patientId, @Valid @RequestBody RecordConsent in) { CurrentUser u = user(); return privacy.recordConsent(u, branch.current(u), patientId, in); }

    @PostMapping(value = "/api/patients/{patientId}/privacy/consents", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "changePatientConsent", summary = "Give or withdraw consent to service messages or offers")
    PatientPrivacy change(@PathVariable UUID patientId, @Valid @RequestBody ChangeConsent in) { CurrentUser u = user(); return privacy.changeConsent(u, branch.current(u), patientId, in); }

    @PostMapping(value = "/api/patients/{patientId}/privacy/requests", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "newDataRequest", summary = "Record a data-rights request or grievance; due in 90 days")
    DataRequest request(@PathVariable UUID patientId, @Valid @RequestBody NewDataRequest in) { CurrentUser u = user(); return privacy.newRequest(u, branch.current(u), patientId, in); }

    @GetMapping("/api/privacy/requests")
    @Operation(operationId = "listDataRequests", summary = "Requests at the branch, open and soonest due first (PRIVACY_MANAGE)")
    List<DataRequest> requests(@RequestParam(defaultValue = "false") boolean openOnly) { CurrentUser u = user(); return privacy.requests(u, branch.current(u), openOnly); }

    @PostMapping(value = "/api/privacy/requests/{id}/decide", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "decideDataRequest", summary = "Answer a request: done or refused, with the response the person gets (PRIVACY_MANAGE)")
    DataRequest decide(@PathVariable UUID id, @Valid @RequestBody DecideRequest in) { CurrentUser u = user(); return privacy.decide(u, branch.current(u), id, in); }

    @GetMapping(value = "/api/privacy/requests/{id}/summary", produces = MediaType.TEXT_HTML_VALUE)
    @Operation(operationId = "dataRequestSummary", summary = "The summary of the patient's data and who it was shared with, to answer an access request (PRIVACY_MANAGE)")
    ResponseEntity<String> summary(@PathVariable UUID id) { CurrentUser u = user(); return page(privacy.summaryPage(u, branch.current(u), id)); }
}
