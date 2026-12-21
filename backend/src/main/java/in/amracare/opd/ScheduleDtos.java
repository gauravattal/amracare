package in.amracare.opd;

import in.amracare.opd.SessionCalendar.Kind;
import in.amracare.opd.SessionCalendar.Status;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.*;

import java.time.*;
import java.util.List;
import java.util.UUID;

/** Requests and answers of the DEV-025 schedule endpoints. Times are the branch's local time ("HH:mm[:ss]"). */
public final class ScheduleDtos {
    private ScheduleDtos() {}

    // ---------------------------------------------------------------- doctors

    public record NewDoctor(
        @NotBlank @Size(max = 120) String fullName,
        @NotBlank @Size(max = 80) String specialty,
        @Size(max = 120) String qualification,
        @Size(max = 40) String registrationNumber,
        @Schema(description = "Usual minutes per patient; default 10") @Min(3) @Max(120) Integer slotMinutes,
        @Schema(description = "DEV-020: the doctor's department, if any") UUID departmentId) {}

    public record DoctorUpdate(
        @NotBlank @Size(max = 120) String fullName,
        @NotBlank @Size(max = 80) String specialty,
        @Size(max = 120) String qualification,
        @Size(max = 40) String registrationNumber,
        @NotNull @Min(3) @Max(120) Integer slotMinutes,
        @NotNull Boolean active,
        @NotNull Integer version,
        @Schema(description = "DEV-020: the doctor's department; empty for none") UUID departmentId) {}

    public record Doctor(@NotNull UUID id, @NotNull String fullName, @NotNull String specialty, String qualification,
                         String registrationNumber, @NotNull Integer slotMinutes, @NotNull Boolean active,
                         @NotNull Boolean hasLogin, @NotNull Integer version, UUID departmentId) {}

    // ---------------------------------------------------------------- weekly timetable

    public record NewRule(
        @NotNull UUID doctorId,
        @NotNull UUID facilityId,
        @Schema(description = "ISO weekday: 1 Monday … 7 Sunday") @NotNull @Min(1) @Max(7) Integer weekday,
        @NotNull LocalTime start,
        @Schema(description = "Not after start = the session ends after midnight (EC-16)") @NotNull LocalTime end,
        @Schema(description = "Default: the doctor's usual minutes") @Min(3) @Max(120) Integer slotMinutes,
        @Min(1) @Max(500) Integer maxPatients,
        @Size(max = 40) String room,
        @Schema(description = "First day; default today") LocalDate validFrom) {}

    /** New hours from a date on: the old rule ends the day before, a new one starts (the past stays as it was). */
    public record RuleChange(
        @NotNull LocalTime start, @NotNull LocalTime end,
        @NotNull @Min(3) @Max(120) Integer slotMinutes,
        @Min(1) @Max(500) Integer maxPatients,
        @Size(max = 40) String room,
        @NotNull LocalDate fromDate) {}

    public record RuleEnd(@Schema(description = "The first day without this session") @NotNull LocalDate fromDate) {}

    public record Rule(@NotNull UUID id, @NotNull UUID doctorId, @NotNull UUID facilityId, @NotNull String facilityName,
                       @NotNull Integer weekday, @NotNull LocalTime start, @NotNull LocalTime end,
                       @NotNull Boolean pastMidnight, @NotNull Integer slotMinutes, Integer maxPatients, String room,
                       @NotNull LocalDate validFrom, LocalDate validTo, @NotNull Boolean current) {}

    // ---------------------------------------------------------------- exceptions

    public record Leave(
        @NotNull LocalDate fromDate, @NotNull LocalDate toDate,
        @Schema(description = "Only this branch; left out = every branch") UUID facilityId,
        @NotBlank @Size(max = 300) String reason) {}

    public record SessionOff(@NotNull UUID ruleId, @NotNull LocalDate date, @NotBlank @Size(max = 300) String reason) {}

    public record SessionHours(
        @NotNull UUID ruleId, @NotNull LocalDate date,
        @NotNull LocalTime start, @NotNull LocalTime end,
        @Min(3) @Max(120) Integer slotMinutes, @Min(1) @Max(500) Integer maxPatients, @Size(max = 40) String room,
        @NotBlank @Size(max = 300) String reason) {}

    public record ExtraSession(
        @NotNull UUID doctorId, @NotNull UUID facilityId, @NotNull LocalDate date,
        @NotNull LocalTime start, @NotNull LocalTime end,
        @Min(3) @Max(120) Integer slotMinutes, @Min(1) @Max(500) Integer maxPatients, @Size(max = 40) String room,
        @NotBlank @Size(max = 300) String reason) {}

    public record Undo(@NotBlank @Size(max = 300) String reason) {}

    public record ScheduleException(
        @NotNull UUID id, @NotNull UUID doctorId, @NotNull Kind kind, UUID facilityId, String facilityName, UUID ruleId,
        @NotNull LocalDate fromDate, @NotNull LocalDate toDate, LocalTime start, LocalTime end, Integer slotMinutes,
        Integer maxPatients, String room, @NotNull String reason, @NotNull Instant createdAt, Instant undoneAt,
        String undoReason,
        @Schema(description = "Sessions this takes away or changes (on the answer to a new exception)") Integer sessionsAffected) {}

    // ---------------------------------------------------------------- sessions

    public record Session(
        @NotNull String key, @NotNull LocalDate date, @NotNull UUID doctorId, @NotNull String doctorName,
        @NotNull String specialty, @NotNull UUID facilityId, @NotNull String facilityName,
        @NotNull LocalDateTime start, @NotNull LocalDateTime end, @NotNull Integer slotMinutes, Integer maxPatients,
        String room, UUID ruleId, UUID exceptionId, @NotNull Status status,
        @Schema(description = "Other hours than the timetable today") @NotNull Boolean changed,
        @Schema(description = "Why it is off or changed, or why the extra session was added") String reason,
        @NotNull Boolean extra,
        @Schema(description = "Slot start times; empty unless the session is open") @NotNull List<LocalDateTime> slots) {}
}
