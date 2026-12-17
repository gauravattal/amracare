package in.amracare.opd;

import in.amracare.api.Idempotent;
import in.amracare.identity.*;
import in.amracare.opd.AppointmentDtos.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/** DEV-026 staff endpoints: appointments and the waitlist. Appointments checks permissions (handbook 9i). */
@RestController
@Tag(name = "appointments", description = "Booking, check-in, cancelling (deleting) appointments, and the waitlist")
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
class AppointmentController {
    private final Appointments appointments;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    AppointmentController(Appointments appointments, CurrentUserProvider users, WorkingBranch branch) {
        this.appointments = appointments; this.users = users; this.branch = branch;
    }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    @GetMapping("/api/session-book")
    @Operation(operationId = "getSessionBook", summary = "One session's slots, appointments and waitlist")
    SessionBook book(@RequestParam String key, @RequestParam(defaultValue = "false") boolean includeCancelled) {
        return appointments.sessionBook(user(), key, includeCancelled);
    }

    @GetMapping("/api/patients/{id}/appointments")
    @Operation(operationId = "listPatientAppointments", summary = "A patient's appointments from some days ago on (default 30)")
    List<Appointment> forPatient(@PathVariable UUID id, @RequestParam(defaultValue = "30") int daysBack) {
        CurrentUser u = user();
        return appointments.forPatient(u, branch.current(u), id, daysBack);
    }

    @PostMapping(value = "/api/appointments", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Idempotent
    @Operation(operationId = "bookAppointment", summary = "Book a slot for a patient")
    Appointment book(@Valid @RequestBody NewAppointment in) { return appointments.book(user(), in); }

    @PostMapping(value = "/api/appointments/{id}/check-in")
    @Idempotent
    @Operation(operationId = "checkInAppointment", summary = "The patient has arrived (EC-14: on time keeps the slot's place)")
    Appointment checkIn(@PathVariable UUID id) { return appointments.checkIn(user(), id); }

    @PostMapping(value = "/api/appointments/{id}/cancel", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "cancelAppointment",
        summary = "Cancel (delete) an appointment with a reason; it leaves the lists but stays in the history")
    Appointment cancel(@PathVariable UUID id, @Valid @RequestBody CancelAppointment in) { return appointments.cancel(user(), id, in); }

    @PostMapping(value = "/api/waitlist", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Idempotent
    @Operation(operationId = "joinWaitlist", summary = "Put a patient on a full session's waitlist")
    WaitlistEntry join(@Valid @RequestBody NewWaitlistEntry in) { return appointments.join(user(), in); }

    @PostMapping("/api/waitlist/{id}/accept")
    @Idempotent
    @Operation(operationId = "acceptWaitlistOffer", summary = "The patient takes the offered slot (EC-15)")
    WaitlistEntry accept(@PathVariable UUID id) { return appointments.accept(user(), id); }

    @PostMapping("/api/waitlist/{id}/decline")
    @Idempotent
    @Operation(operationId = "declineWaitlistOffer", summary = "The patient does not want the offered slot; it goes to the next")
    WaitlistEntry decline(@PathVariable UUID id) { return appointments.decline(user(), id); }

    @PostMapping(value = "/api/waitlist/{id}/remove", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "removeFromWaitlist", summary = "Take a patient off the waitlist")
    WaitlistEntry remove(@PathVariable UUID id, @Valid @RequestBody RemoveWaitlistEntry in) { return appointments.remove(user(), id, in); }
}
