package in.amracare.patientapp;

import in.amracare.identity.CurrentUserProvider;
import in.amracare.identity.TokenClaims;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/** DEV-090: AmraCare operations work through patients' login deletion requests (OPS_MANAGE). */
@RestController
class LoginDeletionController {
    private final LoginDeletions deletions;
    private final CurrentUserProvider users;
    LoginDeletionController(LoginDeletions deletions, CurrentUserProvider users) { this.deletions = deletions; this.users = users; }

    @GetMapping(value = "/api/platform/login-deletions", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "listLoginDeletions", summary = "Patients' requests to delete their login, open ones first")
    List<LoginDeletions.Row> list() { return deletions.list(users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user"))); }

    @PostMapping(value = "/api/platform/login-deletions/{id}/done", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "loginDeletionDone", summary = "Mark a request done once the login is deleted in Keycloak")
    LoginDeletions.Row done(@PathVariable UUID id, @Valid @RequestBody LoginDeletions.Done in) {
        return deletions.done(users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")), id, in);
    }
}
