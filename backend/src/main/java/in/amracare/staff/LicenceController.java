package in.amracare.staff;

import in.amracare.identity.CurrentUser;
import in.amracare.identity.CurrentUserProvider;
import in.amracare.identity.TokenClaims;
import in.amracare.identity.WorkingBranch;
import in.amracare.api.Idempotent;
import in.amracare.staff.LicenceDtos.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/** DEV-080 staff licences (handbook 9be, EC-55). */
@RestController
@Tag(name = "staff")
class LicenceController {
    private final Licences licences;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    LicenceController(Licences licences, CurrentUserProvider users, WorkingBranch branch) { this.licences = licences; this.users = users; this.branch = branch; }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    @GetMapping(value = "/api/staff-licences", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "listStaffLicences", summary = "Each nurse's, pharmacist's and doctor's licence, with what is due, expired or missing")
    List<Licence> list() { CurrentUser u = user(); return licences.list(u, branch.current(u)); }

    @PostMapping(value = "/api/staff/{id}/licences", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "recordStaffLicence", summary = "Record a licence or its renewal; a renewal lifts a hold at once")
    List<Licence> record(@PathVariable UUID id, @Valid @RequestBody NewLicence in) { CurrentUser u = user(); return licences.record(u, branch.current(u), id, in); }

    @GetMapping(value = "/api/me/licences", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "myLicences", summary = "The signed-in person's licences and any role held back because one expired")
    Mine mine() { return licences.mine(user()); }
}
