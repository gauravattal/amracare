package in.amracare.opd;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.*;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/** Requests and answers of the DEV-027 token queue endpoints (handbook 9j). Times are India's local time. */
public final class QueueDtos {
    private QueueDtos() {}

    /** EMERGENCY jumps the line (EC-12); BOOKED is an on-time appointment (EC-14) placed by its slot time. */
    public enum Kind { WALK_IN, BOOKED, EMERGENCY }
    /** WAITING in line; CALLED = with the doctor now; SKIPPED = missed twice (EC-13); NO_SHOW = still skipped when the session ended. */
    public enum TokenStatus { WAITING, CALLED, DONE, SKIPPED, NO_SHOW, CANCELLED, MOVED }
    public enum Direction { UP, DOWN }

    public record Token(
        @NotNull UUID id, @NotNull Integer number, @NotNull UUID patientId, @NotNull String patientName,
        @NotNull String patientNumber, @NotNull Kind kind, @NotNull TokenStatus status,
        @Schema(description = "WAITING only: patients before this one in line") Integer ahead,
        @Schema(description = "EC-13: missed once and put back in line") @NotNull Boolean recalled,
        UUID appointmentId, @Schema(description = "BOOKED: the appointment's slot") LocalDateTime slotStart,
        @NotNull Instant issuedAt, Instant calledAt, Instant finishedAt, String note, String cancelReason,
        @Schema(description = "MOVED: the token number in the other doctor's queue") Integer movedToNumber,
        @NotNull Integer version) {}

    public record QueueView(
        @NotNull ScheduleDtos.Session session,
        @Schema(description = "The token with the doctor now") Token nowServing,
        @Schema(description = "In order: the first is called next") @NotNull List<Token> waiting,
        @Schema(description = "Missed twice; can be put back in line until the session ends") @NotNull List<Token> skipped,
        @Schema(description = "Done, no-show, cancelled and moved, newest first (at most 50)") @NotNull List<Token> finished,
        @NotNull Integer doneCount,
        @Schema(description = "The number the next token gets") @NotNull Integer nextNumber,
        @NotNull Boolean acceptingTokens,
        @Schema(description = "Why tokens cannot be issued: session-closed, not-yet-open, session-ended, queue-moved") String closedReason,
        @Schema(description = "EC-11: the doctor is running this many minutes late") Integer lateMinutes,
        @Schema(description = "EC-11: the queue was moved to this session") String movedTo,
        String movedToDoctor, String moveReason,
        @Schema(description = "Changes on every queue change; send it back with next, back, jump and restart-numbering") @NotNull Integer version) {}

    public record NewToken(
        @NotBlank @Size(max = 120) String sessionKey, @NotNull UUID patientId,
        @Schema(description = "EC-12: goes to the front of the line, after other emergencies") Boolean emergency,
        @Size(max = 300) String note,
        @Schema(description = "Send the token message (app first, then the hospital's choice). Default true") Boolean tellPatient) {}

    /** next and back: version is the queue version the screen showed (two desks pressing at once: one wins). */
    public record QueueAction(@NotBlank @Size(max = 120) String sessionKey, @NotNull Integer version) {}

    public record JumpTo(@NotBlank @Size(max = 120) String sessionKey, @NotNull Integer version,
                         @NotNull @Min(1) @Max(9999) Integer number) {}

    public record RestartNumbering(@NotBlank @Size(max = 120) String sessionKey, @NotNull Integer version,
                                   @Schema(description = "The next token gets this number (must not be used yet in this session)")
                                   @NotNull @Min(1) @Max(9999) Integer from) {}

    public record MoveToken(@NotNull Direction direction) {}

    public record CancelToken(@NotBlank @Size(max = 300) String reason) {}

    public record DoctorLate(@NotBlank @Size(max = 120) String sessionKey, @NotNull @Min(5) @Max(240) Integer minutes,
                             @Schema(description = "Tell waiting and booked patients once. Default true") Boolean tellPatients) {}

    public record MoveSession(@NotBlank @Size(max = 120) String sessionKey, @NotBlank @Size(max = 120) String toSessionKey,
                              @NotBlank @Size(max = 300) String reason) {}

    public record MoveResult(@NotNull QueueView queue, @NotNull Integer tokensMoved, @NotNull Integer appointmentsMoved,
                             @Schema(description = "Booked patients with no free slot, put on the other doctor's waitlist") @NotNull Integer waitlisted,
                             @NotNull Integer patientsTold) {}

    public record LateResult(@NotNull QueueView queue, @NotNull Integer patientsTold) {}
}
