package in.amracare.opd;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.*;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/** Requests and answers of the DEV-026 appointment and waitlist endpoints (handbook 9i). Times are India's local time. */
public final class AppointmentDtos {
    private AppointmentDtos() {}

    /** MOVED: re-booked with another doctor because this one was absent (EC-11, DEV-027). */
    public enum Source { DESK, PHONE, WAITLIST, DOCTOR, MOVED, WEB }
    public enum Status { BOOKED, ARRIVED, CANCELLED }
    /** EC-14: an on-time booked patient keeps the slot's place; a late one joins the walk-in queue. */
    public enum JoinsAs { BOOKED, WALK_IN }
    public enum WaitStatus { WAITING, OFFERED, BOOKED, DECLINED, EXPIRED, REMOVED }
    public enum SlotState { FREE, BOOKED, HELD, PAST }

    public record NewAppointment(
        @NotBlank @Size(max = 120) String sessionKey,
        @NotNull LocalDateTime slotStart,
        @NotNull UUID patientId,
        @Schema(description = "Default DESK. WAITLIST is set by accepting an offer and MOVED by moving a queue, not here") Source source,
        @Size(max = 300) String note,
        @Schema(description = "Send the patient a message (app first, then the hospital's choice). Default: false for DESK, true otherwise") Boolean tellPatient) {}

    /** "Delete" at the desk: the appointment leaves the lists, the row and the reason stay in the history. */
    public record CancelAppointment(@NotBlank @Size(max = 300) String reason,
                                    @Schema(description = "Send the patient a message (app first, then the hospital's choice). Default true") Boolean tellPatient) {}

    public record Appointment(
        @NotNull UUID id, @NotNull String sessionKey, @NotNull LocalDate sessionDate, @NotNull LocalDateTime slotStart,
        @NotNull Integer slotMinutes, @NotNull UUID doctorId, @NotNull String doctorName, @NotNull UUID facilityId,
        @NotNull UUID patientId, @NotNull String patientName, @NotNull String patientNumber, String patientPhone,
        @NotNull Source source, @NotNull Status status, String note, @NotNull Instant bookedAt, Instant arrivedAt,
        Boolean arrivedOnTime,
        @Schema(description = "After check-in: BOOKED keeps the slot's place, WALK_IN joins the walk-in queue (EC-14)") JoinsAs joinsAs,
        Instant cancelledAt, String cancelReason, @NotNull Integer version,
        @Schema(description = "DEV-027: the queue token given at check-in, if any") Integer tokenNumber) {}

    public record NewWaitlistEntry(@NotBlank @Size(max = 120) String sessionKey, @NotNull UUID patientId, @Size(max = 300) String note) {}

    public record RemoveWaitlistEntry(@NotBlank @Size(max = 300) String reason) {}

    public record WaitlistEntry(
        @NotNull UUID id, @NotNull String sessionKey, @NotNull UUID patientId, @NotNull String patientName,
        @NotNull String patientNumber, String patientPhone, @NotNull WaitStatus status,
        @Schema(description = "Place among those still waiting, from 1") Integer position, @NotNull Instant createdAt,
        LocalDateTime offerSlotStart, Instant offerExpiresAt, UUID appointmentId, String note, String resolveReason) {}

    public record Slot(@NotNull LocalDateTime start, @NotNull SlotState state, UUID appointmentId,
                       @Schema(description = "The waitlist entry holding an offer for this slot") UUID heldBy) {}

    /** Everything the desk needs about one session: its slots, appointments and waitlist. */
    public record SessionBook(
        @NotNull ScheduleDtos.Session session, @NotNull List<Slot> slots, @NotNull List<Appointment> appointments,
        @NotNull List<WaitlistEntry> waitlist, @NotNull Integer booked, @NotNull Integer free,
        @Schema(description = "No slot can be booked: add to the waitlist") @NotNull Boolean full,
        @NotNull Integer graceMinutes, @NotNull Integer offerMinutes) {}
}
