package in.amracare.claims;

import in.amracare.api.Idempotent;
import in.amracare.claims.ClaimTrackerDtos.*;
import in.amracare.identity.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** DEV-073 the claim tracker. ClaimTracker checks the permissions (CLAIM_MANAGE; CLAIM_WRITE_OFF to decide a write-off). */
@RestController
@Tag(name = "claims", description = "Payers, pre-authorisation and claims")
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
class ClaimTrackerController {
    private final ClaimTracker tracker;
    private final Receivables receivables;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    ClaimTrackerController(ClaimTracker tracker, Receivables receivables, CurrentUserProvider users, WorkingBranch branch) { this.tracker = tracker; this.receivables = receivables; this.users = users; this.branch = branch; }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    @GetMapping("/api/claims")
    @Operation(operationId = "listClaims", summary = "The branch's claims, newest first (status to keep only one kind)")
    List<Summary> list(@RequestParam(required = false) ClaimStatus status) { CurrentUser u = user(); return tracker.list(u, branch.current(u), status); }

    @GetMapping("/api/claims/to-file")
    @Operation(operationId = "listClaimsToFile", summary = "Final bills with a payer's share and no claim yet")
    List<ToFile> toFile() { CurrentUser u = user(); return tracker.toFile(u, branch.current(u)); }

    @GetMapping("/api/claims/queries-due")
    @Operation(operationId = "listClaimQueriesDue", summary = "EC-47: open queries, soonest deadline first")
    List<QueryDue> due() { CurrentUser u = user(); return tracker.queriesDue(u, branch.current(u)); }

    @GetMapping("/api/claims/rejections")
    @Operation(operationId = "claimRejectionReport", summary = "EC-49: rejections by payer and reason between two dates")
    List<RejectionRow> rejections(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                  @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        CurrentUser u = user(); return tracker.rejections(u, branch.current(u), from, to);
    }

    @GetMapping("/api/claims/receivables")
    @Operation(operationId = "claimReceivables", summary = "DEV-074: what payers still owe, by payer and age, as of a date (default today); CLAIM_MANAGE or REPORTS_VIEW")
    ClaimTrackerDtos.Receivables receivables(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
        CurrentUser u = user(); return receivables.report(u, branch.current(u), asOf);
    }

    @GetMapping("/api/claims/settings")
    @Operation(operationId = "getClaimsSetting", summary = "Who is reminded before a query's deadline")
    Setting setting() { CurrentUser u = user(); return tracker.setting(u, branch.current(u)); }

    @PutMapping(value = "/api/claims/settings", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "saveClaimsSetting", summary = "Set the reminder mobile and how many days before a deadline it is reminded")
    Setting saveSetting(@Valid @RequestBody SaveSetting in) { CurrentUser u = user(); return tracker.saveSetting(u, branch.current(u), in); }

    @PostMapping(value = "/api/claims", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "makeClaim", summary = "Make the claim for a final bill's payer's share")
    Claim create(@Valid @RequestBody NewClaim in) { CurrentUser u = user(); return tracker.create(u, branch.current(u), in); }

    @GetMapping("/api/claims/{id}")
    @Operation(operationId = "getClaim", summary = "A claim and everything recorded on it")
    Claim get(@PathVariable UUID id) { CurrentUser u = user(); return tracker.get(u, branch.current(u), id); }

    @PostMapping(value = "/api/claims/{id}/submit", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "submitClaim", summary = "Record that the claim was sent, with the payer's claim number")
    Claim submit(@PathVariable UUID id, @Valid @RequestBody Submit in) { CurrentUser u = user(); return tracker.submit(u, branch.current(u), id, in); }

    @PostMapping(value = "/api/claims/{id}/queries", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "recordClaimQuery", summary = "EC-47: the payer's query and its deadline")
    Claim query(@PathVariable UUID id, @Valid @RequestBody Query in) { CurrentUser u = user(); return tracker.query(u, branch.current(u), id, in); }

    @PostMapping(value = "/api/claims/{id}/queries/{queryId}/answer", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "answerClaimQuery", summary = "Record the answer sent to the payer's query")
    Claim answer(@PathVariable UUID id, @PathVariable UUID queryId, @Valid @RequestBody Answer in) { CurrentUser u = user(); return tracker.answer(u, branch.current(u), id, queryId, in); }

    @PostMapping(value = "/api/claims/{id}/enhance", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "enhanceClaim", summary = "Ask the payer for a larger total (before any settlement)")
    Claim enhance(@PathVariable UUID id, @Valid @RequestBody Enhance in) { CurrentUser u = user(); return tracker.enhance(u, branch.current(u), id, in); }

    @PostMapping(value = "/api/claims/{id}/settlements", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "settleClaim", summary = "EC-48: money from the payer, with deduction lines and reasons")
    Claim settle(@PathVariable UUID id, @Valid @RequestBody Settle in) { CurrentUser u = user(); return tracker.settle(u, branch.current(u), id, in); }

    @PostMapping(value = "/api/claims/{id}/reject", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "rejectClaim", summary = "EC-49: the payer rejected the claim, with its reason")
    Claim reject(@PathVariable UUID id, @Valid @RequestBody Reject in) { CurrentUser u = user(); return tracker.reject(u, branch.current(u), id, in); }

    @PostMapping(value = "/api/claims/{id}/appeal", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "appealClaim", summary = "Send a rejected claim again")
    Claim appeal(@PathVariable UUID id, @Valid @RequestBody Appeal in) { CurrentUser u = user(); return tracker.appeal(u, branch.current(u), id, in); }

    @PostMapping(value = "/api/claims/{id}/to-patient", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "moveClaimToPatient", summary = "What the payer will not pay, moved to the patient's account")
    Claim toPatient(@PathVariable UUID id, @Valid @RequestBody Shortfall in) { CurrentUser u = user(); return tracker.toPatient(u, branch.current(u), id, in); }

    @PostMapping(value = "/api/claims/{id}/write-off", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "askClaimWriteOff", summary = "Ask to write off what the payer will not pay; another person approves")
    Claim askWriteOff(@PathVariable UUID id, @Valid @RequestBody Shortfall in) { CurrentUser u = user(); return tracker.askWriteOff(u, branch.current(u), id, in); }

    @PostMapping(value = "/api/claims/{id}/write-off/{askId}/decide", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "decideClaimWriteOff", summary = "Approve or refuse a write-off (CLAIM_WRITE_OFF; not the person who asked)")
    Claim decide(@PathVariable UUID id, @PathVariable UUID askId, @Valid @RequestBody WriteOffDecision in) {
        CurrentUser u = user(); return tracker.decideWriteOff(u, branch.current(u), id, askId, in);
    }

    @PostMapping(value = "/api/claims/{id}/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(operationId = "uploadClaimDocument", summary = "Keep a claim paper (PDF, JPEG or PNG, at most 10 MB); the same uploadId saves once")
    Claim upload(@PathVariable UUID id, @RequestPart("file") MultipartFile file, @RequestParam String uploadId, @RequestParam String name) throws IOException {
        if (file.getSize() > 10L * 1024 * 1024) throw new in.amracare.shared.UserError("file-size", "The file must be at most 10 MB.");
        CurrentUser u = user(); return tracker.upload(u, branch.current(u), id, uploadId, name, file.getBytes(), file.getOriginalFilename());
    }

    @GetMapping(value = "/api/claims/{id}/documents/{documentId}", produces = {MediaType.APPLICATION_PDF_VALUE, MediaType.IMAGE_JPEG_VALUE, MediaType.IMAGE_PNG_VALUE})
    @Operation(operationId = "getClaimDocument", summary = "A claim paper (opening it is audited)")
    ResponseEntity<byte[]> download(@PathVariable UUID id, @PathVariable UUID documentId) {
        CurrentUser u = user();
        var f = tracker.download(u, branch.current(u), id, documentId);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(f.contentType()))
            .header("Content-Disposition", "inline; filename=\"" + f.fileName() + "\"").header("Cache-Control", "no-store").body(f.bytes());
    }
}
