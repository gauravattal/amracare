package in.amracare.staff;

import in.amracare.api.Idempotent;
import in.amracare.identity.*;
import in.amracare.shared.UserError;
import in.amracare.staff.StaffDtos.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

/** DEV-021 (handbook 9ah): staff management (STAFF_MANAGE) and the invitation link's page (no sign-in). */
@RestController
@Tag(name = "staff", description = "Staff logins: invite, change, turn off and on; owners alone manage owner and admin logins")
class StaffController {
    private final Staff staff;
    private final StaffJoin join;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    StaffController(Staff staff, StaffJoin join, CurrentUserProvider users, WorkingBranch branch) {
        this.staff = staff; this.join = join; this.users = users; this.branch = branch;
    }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    @GetMapping(value = "/api/staff", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "listStaff", summary = "The hospital's staff logins")
    List<StaffMember> list() { CurrentUser u = user(); return staff.list(u, branch.current(u)); }

    @PostMapping(value = "/api/staff", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "inviteStaff", summary = "Invite: the login is made switched off; a link to choose the password goes to their mobile (3 days)")
    StaffMember invite(@Valid @RequestBody InviteStaff in) { CurrentUser u = user(); return staff.invite(u, branch.current(u), in); }

    @PutMapping(value = "/api/staff/{id}", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "updateStaff", summary = "Change name, mobile, roles, branches or the linked doctor")
    StaffMember update(@PathVariable UUID id, @Valid @RequestBody UpdateStaff in) { CurrentUser u = user(); return staff.update(u, branch.current(u), id, in); }

    @PostMapping(value = "/api/staff/{id}/disable", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "disableStaff", summary = "Turn a login off now, with a reason; their sessions end")
    StaffMember disable(@PathVariable UUID id, @Valid @RequestBody DisableStaff in) { CurrentUser u = user(); return staff.disable(u, branch.current(u), id, in); }

    @PostMapping(value = "/api/staff/{id}/enable", produces = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "enableStaff", summary = "Turn a login back on")
    StaffMember enable(@PathVariable UUID id) { CurrentUser u = user(); return staff.enable(u, branch.current(u), id); }

    @PostMapping(value = "/api/staff/{id}/link", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "sendStaffLink", summary = "Send a new link to choose a password (a missed invitation or a forgotten password); older links stop")
    StaffMember link(@PathVariable UUID id, @Valid @RequestBody SendLink in) { CurrentUser u = user(); return staff.resendLink(u, branch.current(u), id, in); }

    @GetMapping(value = "/api/staff/{id}/history", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "staffHistory", summary = "Every change to this login, newest first, from the audit log")
    List<StaffChange> history(@PathVariable UUID id) { CurrentUser u = user(); return staff.history(u, branch.current(u), id); }

    // ---------------------------------------------------------------- the link (no sign-in; the code is the key)

    static ResponseEntity<String> html(HttpStatus status, String body) {
        return ResponseEntity.status(status).contentType(new MediaType("text", "html", StandardCharsets.UTF_8))
            .cacheControl(CacheControl.noStore())
            .header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; form-action 'self'; base-uri 'none'; frame-ancestors 'none'")
            .header("Referrer-Policy", "no-referrer").header("X-Robots-Tag", "noindex").header("X-Content-Type-Options", "nosniff")
            .body(body);
    }

    @GetMapping("/api/join/{code}")
    ResponseEntity<String> page(@PathVariable String code) {
        return join.open(code).map(i -> html(HttpStatus.OK, JoinPage.form(i, "/api/join/" + code, null)))
            .orElseGet(() -> html(HttpStatus.NOT_FOUND, JoinPage.gone("en")));
    }

    @PostMapping(value = "/api/join/{code}", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    ResponseEntity<String> choose(@PathVariable String code, @RequestParam MultiValueMap<String, String> form) {
        try {
            var i = join.choose(code, form.getFirst("password"), form.getFirst("again"));
            return html(HttpStatus.OK, JoinPage.done(i, join.publicUrl));
        } catch (UserError e) {
            return join.open(code).map(i -> html(HttpStatus.UNPROCESSABLE_ENTITY, JoinPage.form(i, "/api/join/" + code, JoinPage.error(i.lang(), e.code()))))
                .orElseGet(() -> html(HttpStatus.NOT_FOUND, JoinPage.gone("en")));
        }
    }
}
