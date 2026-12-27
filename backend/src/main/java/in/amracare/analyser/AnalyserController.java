package in.amracare.analyser;

import in.amracare.analyser.AnalyserDtos.*;
import in.amracare.api.Idempotent;
import in.amracare.identity.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/** DEV-096 lab analysers (handbook 9bl). The bridge's endpoint is outside the staff API and checks its own key. */
@RestController
@Tag(name = "lab-analysers")
class AnalyserController {
    private final Analysers analysers;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;
    AnalyserController(Analysers analysers, CurrentUserProvider users, WorkingBranch branch) { this.analysers = analysers; this.users = users; this.branch = branch; }
    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    @GetMapping(value = "/api/lab-analysers", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "listAnalysers", summary = "The working branch's analysers")
    List<Analyser> list() { CurrentUser u = user(); return analysers.list(u, branch.current(u)); }

    @PostMapping(value = "/api/lab-analysers", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "addAnalyser", summary = "Add an analyser; its key for the lab bridge is shown once")
    WithKey add(@Valid @RequestBody NewAnalyser in) { CurrentUser u = user(); return analysers.add(u, branch.current(u), in); }

    @PostMapping(value = "/api/lab-analysers/{id}/off", produces = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "switchAnalyserOff", summary = "Stop accepting its messages")
    Analyser off(@PathVariable UUID id) { CurrentUser u = user(); return analysers.setActive(u, branch.current(u), id, false); }

    @PostMapping(value = "/api/lab-analysers/{id}/on", produces = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "switchAnalyserOn", summary = "Accept its messages again")
    Analyser on(@PathVariable UUID id) { CurrentUser u = user(); return analysers.setActive(u, branch.current(u), id, true); }

    @GetMapping(value = "/api/lab-analysers/unmatched", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "listUnmatchedSpecimens", summary = "Results from analysers whose sample id matched no open test (last 30 days)")
    List<Unmatched> unmatched() { CurrentUser u = user(); return analysers.unmatched(u, branch.current(u)); }

    @PostMapping(value = "/api/lab-analysers/unmatched/{id}/attach", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "attachSpecimen", summary = "Attach a result that did not match to the test with this sample id")
    Unmatched attach(@PathVariable UUID id, @Valid @RequestBody Attach in) { CurrentUser u = user(); return analysers.attach(u, branch.current(u), id, in); }

    /** The lab bridge: one analyser message as sent (text), the key in X-Analyser-Key; the answer is the ACK to give back. */
    @PostMapping(value = "/api/lab-bridge/messages", consumes = MediaType.TEXT_PLAIN_VALUE, produces = MediaType.TEXT_PLAIN_VALUE)
    ResponseEntity<String> message(@RequestHeader(value = "X-Analyser-Key", required = false) String key, @RequestBody String raw) {
        if (raw.length() > 200_000) return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).body("too large");
        return analysers.ingest(key, raw).map(a -> ResponseEntity.ok().header("X-Matched", String.valueOf(a.ingest().matched()))
                .header("X-Specimens", String.valueOf(a.ingest().specimens())).contentType(MediaType.TEXT_PLAIN).body(a.ack()))
            .orElseGet(() -> ResponseEntity.status(HttpStatus.UNAUTHORIZED).contentType(MediaType.TEXT_PLAIN).body("unknown or switched-off analyser key"));
    }
}
