package in.amracare.payroll;

import in.amracare.api.Idempotent;
import in.amracare.identity.*;
import in.amracare.payroll.RosterDtos.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** DEV-077 the duty roster and shift swaps. Roster checks the permissions (ROSTER_VIEW; ROSTER_MANAGE to plan and approve). */
@RestController
@Tag(name = "roster", description = "Shifts, the duty roster and shift swaps")
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
class RosterController {
    private final Roster roster;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    RosterController(Roster roster, CurrentUserProvider users, WorkingBranch branch) { this.roster = roster; this.users = users; this.branch = branch; }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    @GetMapping("/api/shifts")
    @Operation(operationId = "listShifts", summary = "The branch's shifts")
    List<Shift> shifts() { CurrentUser u = user(); return roster.shifts(u, branch.current(u)); }

    @PostMapping(value = "/api/shifts", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "addShift", summary = "Add a shift (it ends the next day when its end is at or before its start)")
    List<Shift> addShift(@Valid @RequestBody NewShift in) { CurrentUser u = user(); return roster.addShift(u, branch.current(u), in); }

    @PutMapping(value = "/api/shifts/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "changeShift", summary = "Change a shift for duties planned after; switch it off")
    List<Shift> changeShift(@PathVariable UUID id, @Valid @RequestBody ChangeShift in) { CurrentUser u = user(); return roster.changeShift(u, branch.current(u), id, in); }

    @GetMapping("/api/roster/staff")
    @Operation(operationId = "listRosterStaff", summary = "Active staff at this branch")
    List<Staff> staff() { CurrentUser u = user(); return roster.staff(u, branch.current(u)); }

    @GetMapping("/api/roster")
    @Operation(operationId = "getRoster", summary = "Duties by the day they start, up to 31 days (mine: only my own)")
    List<Duty> roster(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from, @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                      @RequestParam(defaultValue = "false") boolean mine) {
        CurrentUser u = user(); return roster.roster(u, branch.current(u), from, to, mine);
    }

    @PostMapping(value = "/api/roster", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "addDuties", summary = "Add duties, all or none (no overlap for anyone)")
    List<Duty> add(@Valid @RequestBody NewDuties in) { CurrentUser u = user(); return roster.addDuties(u, branch.current(u), in); }

    @PostMapping(value = "/api/roster/{id}/cancel", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "cancelDuty", summary = "Cancel a duty, with a reason")
    Duty cancel(@PathVariable UUID id, @Valid @RequestBody CancelDuty in) { CurrentUser u = user(); return roster.cancelDuty(u, branch.current(u), id, in); }

    @GetMapping("/api/shift-swaps")
    @Operation(operationId = "listShiftSwaps", summary = "Open swaps and those of the last 30 days (planners see all at the branch; others their own)")
    List<Swap> swaps() { CurrentUser u = user(); return roster.swaps(u, branch.current(u)); }

    @PostMapping(value = "/api/shift-swaps", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "askShiftSwap", summary = "Ask a colleague to take your duty, or to exchange duties")
    Swap ask(@Valid @RequestBody NewSwap in) { CurrentUser u = user(); return roster.ask(u, branch.current(u), in); }

    @PostMapping("/api/shift-swaps/{id}/accept")
    @Idempotent
    @Operation(operationId = "acceptShiftSwap", summary = "The colleague accepts; a planner then approves")
    Swap accept(@PathVariable UUID id) { CurrentUser u = user(); return roster.answer(u, branch.current(u), id, true); }

    @PostMapping("/api/shift-swaps/{id}/decline")
    @Idempotent
    @Operation(operationId = "declineShiftSwap", summary = "The colleague declines")
    Swap decline(@PathVariable UUID id) { CurrentUser u = user(); return roster.answer(u, branch.current(u), id, false); }

    @PostMapping("/api/shift-swaps/{id}/withdraw")
    @Idempotent
    @Operation(operationId = "withdrawShiftSwap", summary = "The person who asked withdraws")
    Swap withdraw(@PathVariable UUID id) { CurrentUser u = user(); return roster.withdraw(u, branch.current(u), id); }

    @PostMapping(value = "/api/shift-swaps/{id}/approve", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "approveShiftSwap", summary = "Approve an accepted swap (ROSTER_MANAGE; not one of the two)")
    Swap approve(@PathVariable UUID id, @Valid @RequestBody Decision in) { CurrentUser u = user(); return roster.decide(u, branch.current(u), id, true, in); }

    @PostMapping(value = "/api/shift-swaps/{id}/reject", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "rejectShiftSwap", summary = "Reject an accepted swap")
    Swap reject(@PathVariable UUID id, @Valid @RequestBody Decision in) { CurrentUser u = user(); return roster.decide(u, branch.current(u), id, false, in); }
}
