package in.amracare.opd;

import in.amracare.api.Idempotent;
import in.amracare.identity.*;
import in.amracare.opd.ScheduleDtos.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * DEV-025 staff endpoints: doctors, weekly timetable, leave and one-day changes, sessions and slots.
 * Schedules checks SCHEDULE_READ / SCHEDULE_MANAGE at the branch each thing belongs to (handbook 9h).
 */
@RestController
@Tag(name = "schedules", description = "Doctors, their OPD timetable, leave, and the sessions and slots that follow")
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
class ScheduleController {
    private final Schedules schedules;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    ScheduleController(Schedules schedules, CurrentUserProvider users, WorkingBranch branch) {
        this.schedules = schedules; this.users = users; this.branch = branch;
    }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    // ---------------------------------------------------------------- doctors

    @GetMapping("/api/doctors")
    @Operation(operationId = "listDoctors", summary = "Doctors of the hospital")
    List<Doctor> doctors(@RequestParam(defaultValue = "false") boolean includeInactive) {
        CurrentUser u = user();
        return schedules.doctors(u, branch.current(u), includeInactive);
    }

    @PostMapping(value = "/api/doctors", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Idempotent
    @Operation(operationId = "addDoctor", summary = "Add a doctor")
    Doctor addDoctor(@Valid @RequestBody NewDoctor in) {
        CurrentUser u = user();
        return schedules.addDoctor(u, branch.current(u), in);
    }

    @PutMapping(value = "/api/doctors/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "updateDoctor", summary = "Change a doctor's details, or mark them inactive")
    Doctor updateDoctor(@PathVariable UUID id, @Valid @RequestBody DoctorUpdate in) {
        CurrentUser u = user();
        return schedules.updateDoctor(u, branch.current(u), id, in);
    }

    // ---------------------------------------------------------------- weekly timetable

    @GetMapping("/api/doctors/{id}/rules")
    @Operation(operationId = "listScheduleRules", summary = "A doctor's weekly timetable at every branch (current first, then ended)")
    List<Rule> rules(@PathVariable UUID id) {
        CurrentUser u = user();
        return schedules.rules(u, branch.current(u), id);
    }

    @PostMapping(value = "/api/schedule-rules", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Idempotent
    @Operation(operationId = "addScheduleRule", summary = "Add a weekly session")
    Rule addRule(@Valid @RequestBody NewRule in) { return schedules.addRule(user(), in); }

    @PostMapping(value = "/api/schedule-rules/{id}/change", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "changeScheduleRule", summary = "New hours for a weekly session from a date on")
    Rule changeRule(@PathVariable UUID id, @Valid @RequestBody RuleChange in) { return schedules.changeRule(user(), id, in); }

    @PostMapping(value = "/api/schedule-rules/{id}/end", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "endScheduleRule", summary = "Stop a weekly session from a date on")
    Rule endRule(@PathVariable UUID id, @Valid @RequestBody RuleEnd in) { return schedules.endRule(user(), id, in); }

    // ---------------------------------------------------------------- leave and one-day changes

    @GetMapping("/api/doctors/{id}/exceptions")
    @Operation(operationId = "listScheduleExceptions", summary = "A doctor's leave and one-day changes overlapping the dates")
    List<ScheduleException> exceptions(@PathVariable UUID id,
                                       @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                       @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        CurrentUser u = user();
        return schedules.exceptions(u, branch.current(u), id, from, to);
    }

    @PostMapping(value = "/api/doctors/{id}/leave", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Idempotent
    @Operation(operationId = "addLeave", summary = "The doctor is away on these days (every branch, or one)")
    ScheduleException leave(@PathVariable UUID id, @Valid @RequestBody Leave in) {
        CurrentUser u = user();
        return schedules.addLeave(u, branch.current(u), id, in);
    }

    @PostMapping(value = "/api/sessions/cancel", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Idempotent
    @Operation(operationId = "cancelSession", summary = "One timetable session does not happen on a date")
    ScheduleException cancel(@Valid @RequestBody SessionOff in) { return schedules.cancelSession(user(), in); }

    @PostMapping(value = "/api/sessions/change", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Idempotent
    @Operation(operationId = "changeSessionHours", summary = "Other hours for one timetable session on a date")
    ScheduleException change(@Valid @RequestBody SessionHours in) { return schedules.changeSession(user(), in); }

    @PostMapping(value = "/api/sessions/extra", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Idempotent
    @Operation(operationId = "addExtraSession", summary = "A one-off session")
    ScheduleException extra(@Valid @RequestBody ExtraSession in) { return schedules.extraSession(user(), in); }

    @PostMapping(value = "/api/schedule-exceptions/{id}/undo", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "undoScheduleException", summary = "Undo leave or a one-day change (an extra session is taken away)")
    ScheduleException undo(@PathVariable UUID id, @Valid @RequestBody Undo in) {
        CurrentUser u = user();
        return schedules.undo(u, branch.current(u), id, in);
    }

    // ---------------------------------------------------------------- sessions

    @GetMapping("/api/sessions")
    @Operation(operationId = "listSessions",
        summary = "OPD sessions and slots from a date (default today) for 1–31 days, at the working branch or all of the user's branches")
    List<Session> sessions(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                           @RequestParam(defaultValue = "1") int days,
                           @RequestParam(required = false) UUID doctorId,
                           @RequestParam(defaultValue = "false") boolean allBranches) {
        CurrentUser u = user();
        return schedules.sessions(u, allBranches ? null : branch.current(u), doctorId, from == null ? Schedules.today() : from, days);
    }
}
