package in.amracare.identity;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "identity", description = "Who is signed in")
class MeController {
    private final CurrentUserProvider users;
    private final in.amracare.tenancy.Facilities facilities;
    MeController(CurrentUserProvider users, in.amracare.tenancy.Facilities facilities) { this.users = users; this.facilities = facilities; }

    @GetMapping(value = "/api/me", produces = org.springframework.http.MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "getMe", summary = "The signed-in user: hospital, branches, roles and permissions")
    MeResponse me() {
        CurrentUser u = users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user"));
        var named = facilities.named(u.tenantId(), u.facilityIds()).stream()
            .map(f -> new MeResponse.Branch(f.id(), f.name())).toList();
        return MeResponse.of(u, named);
    }
}
