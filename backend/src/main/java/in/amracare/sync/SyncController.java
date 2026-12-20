package in.amracare.sync;

import in.amracare.devices.Devices;
import in.amracare.identity.*;
import in.amracare.sync.SyncDtos.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/** DEV-043: offline counters send their work here; supervisors settle patient differences (EC-57). */
@RestController
@Tag(name = "sync", description = "Work done on offline counters, and the differences it leaves for a supervisor")
@RequestMapping(value = "/api/sync", produces = MediaType.APPLICATION_JSON_VALUE)
class SyncController {
    private final Sync sync;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    SyncController(Sync sync, CurrentUserProvider users, WorkingBranch branch) { this.sync = sync; this.users = users; this.branch = branch; }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "syncCommands", summary = "Apply this device's offline work in order, once each (X-Device needed); safe to send again")
    SyncResponse sync(@RequestHeader(value = Devices.HEADER, required = false) String device, @Valid @RequestBody SyncRequest in) {
        CurrentUser u = user();
        return sync.apply(u, branch.current(u), device, in);
    }

    @GetMapping("/state")
    @Operation(operationId = "getSyncState", summary = "This device's last applied command and where its offline bill and receipt numbers stand")
    SyncState state(@RequestHeader(value = Devices.HEADER, required = false) String device) { return sync.state(user(), device); }

    @GetMapping("/conflicts")
    @Operation(operationId = "listSyncConflicts", summary = "EC-57: patient differences from offline counters waiting for a supervisor (PATIENT_MERGE)")
    List<Conflict> conflicts() { CurrentUser u = user(); return sync.conflicts(u, branch.current(u)); }

    @PostMapping(value = "/conflicts/{id}/resolve", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "resolveSyncConflict", summary = "Keep the record's value, use the device's, or note a possible duplicate")
    List<Conflict> resolve(@PathVariable UUID id, @Valid @RequestBody Resolve in) { CurrentUser u = user(); return sync.resolve(u, branch.current(u), id, in); }
}
