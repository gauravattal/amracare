package in.amracare.telecon;

import in.amracare.api.Idempotent;
import in.amracare.identity.*;
import in.amracare.telecon.TeleDtos.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/** DEV-095 teleconsultations (handbook 9bk). */
@RestController
@Tag(name = "teleconsultation")
class TeleController {
    private final Teleconsults tele;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;
    TeleController(Teleconsults tele, CurrentUserProvider users, WorkingBranch branch) { this.tele = tele; this.users = users; this.branch = branch; }
    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    @PostMapping(value = "/api/teleconsults", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "startTeleconsult", summary = "Start: the doctor's registration, how the patient was identified, consent, mode, first consult or follow-up")
    Teleconsult start(@Valid @RequestBody Start in) { CurrentUser u = user(); return tele.start(u, branch.current(u), in); }

    @PostMapping(value = "/api/teleconsults/{id}/end", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "endTeleconsult", summary = "End it with the record of the call: complaint, findings, advice, outcome")
    Teleconsult end(@PathVariable UUID id, @Valid @RequestBody End in) { CurrentUser u = user(); return tele.end(u, branch.current(u), id, in); }

    @GetMapping(value = "/api/teleconsults", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "listTeleconsults", summary = "Teleconsultations at the working branch in the last 30 days, newest first")
    List<Teleconsult> recent() { CurrentUser u = user(); return tele.recent(u, branch.current(u)); }

    @GetMapping(value = "/api/teleconsults/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "getTeleconsult", summary = "One teleconsultation with its record (in the patient's access log)")
    Teleconsult get(@PathVariable UUID id) { CurrentUser u = user(); return tele.get(u, branch.current(u), id); }
}
