package in.amracare.identity;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "identity", description = "Who is signed in")
class MeController {
    private final CurrentUserProvider users;
    MeController(CurrentUserProvider users) { this.users = users; }

    @GetMapping(value = "/api/me", produces = org.springframework.http.MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "getMe", summary = "The signed-in user: hospital, branches, roles and permissions")
    MeResponse me() {
        return MeResponse.of(users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")));
    }
}
