package in.amracare.supportaccess;

import in.amracare.api.Idempotent;
import in.amracare.identity.*;
import in.amracare.supportaccess.SupportDtos.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/** DEV-048 (EC-68): support access. /api/support/** for the hospital's owner; /api/support/console/** for AmraCare support. */
@RestController
@Tag(name = "support", description = "Owner-approved, time-limited, audited access for AmraCare support")
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
class SupportController {
    private final Support support;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    SupportController(Support support, CurrentUserProvider users, WorkingBranch branch) { this.support = support; this.users = users; this.branch = branch; }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    // ---- owner
    @GetMapping("/api/support/grants")
    @Operation(operationId = "listSupportGrants", summary = "Support access given by this hospital, newest first (SUPPORT_GRANT)")
    List<SupportGrant> grants() { CurrentUser u = user(); return support.grants(u, branch.current(u)); }

    @PostMapping(value = "/api/support/grants", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "createSupportGrant", summary = "Let AmraCare support see the hospital for 1–72 hours; the code is shown only in this answer")
    SupportGrantCreated create(@Valid @RequestBody NewSupportGrant in) { CurrentUser u = user(); return support.create(u, branch.current(u), in); }

    @PostMapping("/api/support/grants/{id}/revoke")
    @Idempotent
    @Operation(operationId = "revokeSupportGrant", summary = "End support access now")
    SupportGrant revoke(@PathVariable UUID id) { CurrentUser u = user(); return support.revoke(u, branch.current(u), id); }

    @GetMapping("/api/support/grants/{id}/activity")
    @Operation(operationId = "supportGrantActivity", summary = "What support looked at with this access, from the hospital's audit log")
    List<SupportActivity> activity(@PathVariable UUID id) { CurrentUser u = user(); return support.activity(u, branch.current(u), id); }

    // ---- AmraCare support (OPS_MANAGE)
    @PostMapping(value = "/api/support/console/claim", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "claimSupportCode", summary = "Enter the code a hospital's owner gave; binds the access to you")
    SupportSession claim(@Valid @RequestBody SupportClaim in) { return support.claim(user(), in); }

    @GetMapping("/api/support/console/sessions")
    @Operation(operationId = "listSupportSessions", summary = "Your open support access, across hospitals")
    List<SupportSession> sessions() { return support.sessions(user()); }

    @GetMapping("/api/support/console/{grantId}/overview")
    @Operation(operationId = "supportOverview", summary = "The hospital's set-up and counts (logged in the hospital's audit)")
    SupportOverview overview(@PathVariable UUID grantId) { return support.overview(user(), grantId); }

    @GetMapping("/api/support/console/{grantId}/messages")
    @Operation(operationId = "supportMessages", summary = "Messages of the last 7 days by status, and recent failures (logged)")
    SupportMessages messages(@PathVariable UUID grantId) { return support.messages(user(), grantId); }

    @GetMapping("/api/support/console/{grantId}/activity")
    @Operation(operationId = "supportActivity", summary = "The hospital's actions of the last 2 days, without people or details (logged)")
    List<SupportAuditLine> hospitalActivity(@PathVariable UUID grantId) { return support.activity(user(), grantId); }

    @GetMapping("/api/support/console/{grantId}/patients")
    @Operation(operationId = "supportPatients", summary = "Patient lookup by number or name; only when the owner allowed it (logged with the words searched)")
    List<SupportPatient> patients(@PathVariable UUID grantId, @RequestParam String q) { return support.patients(user(), grantId, q); }
}
