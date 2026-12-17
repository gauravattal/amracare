package in.amracare.opd;

import in.amracare.api.Idempotent;
import in.amracare.identity.*;
import in.amracare.opd.QueueDtos.*;
import io.swagger.v3.oas.annotations.Hidden;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.UUID;

/** DEV-027 staff endpoints: the OPD token queue. TokenQueue checks QUEUE_MANAGE at the session's branch (handbook 9j). */
@RestController
@Tag(name = "queue", description = "OPD token queue: tokens, calling patients, missed turns, emergencies, doctor late or absent")
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
class QueueController {
    private final TokenQueue queue;
    private final CurrentUserProvider users;

    QueueController(TokenQueue queue, CurrentUserProvider users) { this.queue = queue; this.users = users; }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    @GetMapping("/api/queue")
    @Operation(operationId = "getQueue", summary = "A session's queue: now serving, waiting in order, skipped, finished")
    QueueView get(@RequestParam String sessionKey) { return queue.view(user(), sessionKey); }

    /**
     * Server-sent events: "event: queue" with {"version": n} after every change; reload GET /api/queue then. Read with
     * fetch (the access token goes in the Authorization header). Not in the API description: the generated clients
     * cannot stream.
     */
    @Hidden
    @GetMapping(value = "/api/queue/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter events(@RequestParam String sessionKey) { return queue.subscribe(user(), sessionKey); }

    @PostMapping(value = "/api/queue/tokens", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Idempotent
    @Operation(operationId = "issueToken", summary = "Give a patient a token (EC-10); an emergency goes to the front (EC-12)")
    Token issue(@Valid @RequestBody NewToken in) { return queue.issue(user(), in); }

    @PostMapping(value = "/api/queue/next", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "callNextToken", summary = "Forward: the patient with the doctor is done, the next is called")
    QueueView next(@Valid @RequestBody QueueAction in) { return queue.next(user(), in); }

    @PostMapping(value = "/api/queue/back", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "undoLastCall", summary = "Back: undo the last call")
    QueueView back(@Valid @RequestBody QueueAction in) { return queue.back(user(), in); }

    @PostMapping(value = "/api/queue/jump", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "jumpToToken", summary = "Call a token by its number")
    QueueView jump(@Valid @RequestBody JumpTo in) { return queue.jump(user(), in); }

    @PostMapping(value = "/api/queue/restart-numbering", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "restartTokenNumbering", summary = "The next token gets this number; later ones count up from it")
    QueueView restart(@Valid @RequestBody RestartNumbering in) { return queue.restartNumbering(user(), in); }

    @PostMapping("/api/queue/tokens/{id}/skip")
    @Idempotent
    @Operation(operationId = "skipToken", summary = "EC-13: the called patient is not here; put back after the next tokens (missed twice: skipped)")
    QueueView skip(@PathVariable UUID id) { return queue.skip(user(), id); }

    @PostMapping("/api/queue/tokens/{id}/put-back")
    @Idempotent
    @Operation(operationId = "putTokenBack", summary = "A skipped patient is here: back in line after the next tokens")
    QueueView putBack(@PathVariable UUID id) { return queue.putBack(user(), id); }

    @PostMapping(value = "/api/queue/tokens/{id}/move", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "moveToken", summary = "One place up or down in line")
    QueueView move(@PathVariable UUID id, @Valid @RequestBody MoveToken in) { return queue.move(user(), id, in); }

    @PostMapping(value = "/api/queue/tokens/{id}/cancel", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "cancelToken", summary = "The patient left; the token ends with a reason")
    QueueView cancel(@PathVariable UUID id, @Valid @RequestBody CancelToken in) { return queue.cancel(user(), id, in); }

    @PostMapping(value = "/api/queue/late", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "doctorLate", summary = "EC-11: the doctor is running late; waiting and booked patients are told once")
    LateResult late(@Valid @RequestBody DoctorLate in) { return queue.late(user(), in); }

    @PostMapping(value = "/api/queue/move-session", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "moveSessionPatients", summary = "EC-11: the doctor is absent; move the line and the appointments to another doctor's session")
    MoveResult moveSession(@Valid @RequestBody MoveSession in) { return queue.moveSession(user(), in); }
}
