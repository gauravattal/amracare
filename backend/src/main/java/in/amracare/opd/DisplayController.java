package in.amracare.opd;

import in.amracare.api.Idempotent;
import in.amracare.identity.*;
import in.amracare.opd.DisplayDtos.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/** DEV-028 waiting-room displays: SETTINGS_MANAGE to manage them; the board itself needs only the secret link. */
@RestController
@Tag(name = "displays", description = "Waiting-room displays: token numbers on a TV")
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
class DisplayController {
    private final Displays displays;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    DisplayController(Displays displays, CurrentUserProvider users, WorkingBranch branch) {
        this.displays = displays; this.users = users; this.branch = branch;
    }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    @GetMapping("/api/displays")
    @Operation(operationId = "listDisplays", summary = "Waiting-room displays of the branches the user manages")
    List<Display> list() { return displays.list(user()); }

    @PostMapping(value = "/api/displays", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Idempotent
    @Operation(operationId = "createDisplay", summary = "A new display for the working branch; the answer holds its secret link code once")
    DisplayCreated create(@Valid @RequestBody NewDisplay in) {
        CurrentUser u = user();
        return displays.create(u, branch.current(u), in);
    }

    @PostMapping("/api/displays/{id}/revoke")
    @Idempotent
    @Operation(operationId = "revokeDisplay", summary = "Stop a display's link at once")
    Display revoke(@PathVariable UUID id) { return displays.revoke(user(), id); }

    /** No sign-in: the code is the secret. 404 when unknown or revoked. Never cached. */
    @GetMapping("/api/display/{code}")
    @Operation(operationId = "getDisplayBoard", summary = "The board a waiting-room display shows: token numbers only")
    ResponseEntity<Board> board(@PathVariable String code) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(displays.board(code));
    }
}
