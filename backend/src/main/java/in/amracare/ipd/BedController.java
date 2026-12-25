package in.amracare.ipd;

import in.amracare.api.Idempotent;
import in.amracare.identity.*;
import in.amracare.ipd.BedDtos.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/** DEV-050 wards, beds, bed classes and the bed board. Beds checks the permissions. */
@RestController
@Tag(name = "ipd", description = "Wards, beds, admissions and discharge")
@RequestMapping(value = "/api", produces = MediaType.APPLICATION_JSON_VALUE)
class BedController {
    private final Beds beds;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    BedController(Beds beds, CurrentUserProvider users, WorkingBranch branch) { this.beds = beds; this.users = users; this.branch = branch; }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    @GetMapping("/bed-board")
    @Operation(operationId = "getBedBoard", summary = "Every ward and bed at the working branch: free, occupied, discharge due, cleaning or blocked")
    BedBoard board(@RequestParam(defaultValue = "false") boolean includeInactive) { CurrentUser u = user(); return beds.board(u, branch.current(u), includeInactive); }

    @GetMapping("/bed-classes")
    @Operation(operationId = "listBedClasses", summary = "Bed classes with their daily rate")
    List<BedClass> classes() { CurrentUser u = user(); return beds.classes(u, branch.current(u)); }

    @PostMapping(value = "/bed-classes", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "addBedClass", summary = "Add a bed class priced by a Room charge (SETTINGS_MANAGE)")
    ResponseEntity<BedClass> addClass(@Valid @RequestBody BedClassInput in) { CurrentUser u = user(); return ResponseEntity.status(201).body(beds.createClass(u, branch.current(u), in)); }

    @PutMapping(value = "/bed-classes/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "updateBedClass", summary = "Rename, re-price or switch off a bed class (SETTINGS_MANAGE)")
    BedClass updateClass(@PathVariable UUID id, @Valid @RequestBody BedClassInput in) { CurrentUser u = user(); return beds.updateClass(u, branch.current(u), id, in); }

    @PostMapping(value = "/wards", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "addWard", summary = "Add a ward at the working branch (SETTINGS_MANAGE)")
    ResponseEntity<Ward> addWard(@Valid @RequestBody WardInput in) { CurrentUser u = user(); return ResponseEntity.status(201).body(beds.createWard(u, branch.current(u), in)); }

    @PutMapping(value = "/wards/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "updateWard", summary = "Rename or switch off a ward (SETTINGS_MANAGE)")
    Ward updateWard(@PathVariable UUID id, @Valid @RequestBody WardInput in) { CurrentUser u = user(); return beds.updateWard(u, branch.current(u), id, in); }

    @PostMapping(value = "/wards/{id}/beds", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "addBeds", summary = "Add beds to a ward (SETTINGS_MANAGE)")
    Ward addBeds(@PathVariable UUID id, @Valid @RequestBody NewBeds in) { CurrentUser u = user(); return beds.addBeds(u, branch.current(u), id, in); }

    @PutMapping(value = "/beds/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "changeBed", summary = "Change a bed's class or switch it off (SETTINGS_MANAGE)")
    Bed changeBed(@PathVariable UUID id, @Valid @RequestBody BedChange in) { CurrentUser u = user(); return beds.changeBed(u, branch.current(u), id, in); }

    @GetMapping("/housekeeping")
    @Operation(operationId = "getHousekeeping", summary = "Beds waiting to be cleaned at the working branch, and today's finished cleanings (DEV-052)")
    Housekeeping housekeeping() { CurrentUser u = user(); return beds.housekeeping(u, branch.current(u)); }

    @PostMapping("/housekeeping/{id}/done")
    @Idempotent
    @Operation(operationId = "markBedCleaned", summary = "Mark a bed cleaned: the task closes and the bed is free (BED_MANAGE)")
    Bed cleaned(@PathVariable UUID id) { CurrentUser u = user(); return beds.markCleaned(u, branch.current(u), id); }

    @PostMapping(value = "/beds/{id}/status", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "setBedStatus", summary = "Mark a cleaned bed free, or block or unblock a bed (BED_MANAGE)")
    Bed setStatus(@PathVariable UUID id, @Valid @RequestBody BedStatusChange in) { CurrentUser u = user(); return beds.setStatus(u, branch.current(u), id, in); }
}
