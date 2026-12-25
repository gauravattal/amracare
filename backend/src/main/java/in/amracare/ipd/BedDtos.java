package in.amracare.ipd;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** DEV-050 wards, beds, bed classes and the bed board (handbook 9aj). */
public final class BedDtos {
    private BedDtos() {}

    @Schema(name = "WardKind")
    public enum WardKind { GENERAL, ICU, MATERNITY, PAEDIATRIC, PRIVATE, OTHER }

    @Schema(name = "BedStatus", description = "FREE, OCCUPIED (set by admissions), CLEANING (after a discharge) or BLOCKED (with a reason)")
    public enum BedStatus { FREE, OCCUPIED, CLEANING, BLOCKED }

    @Schema(name = "BoardState", description = "What the bed board shows: OCCUPIED beds whose expected discharge is today or earlier are DISCHARGE_DUE")
    public enum BoardState { FREE, OCCUPIED, DISCHARGE_DUE, CLEANING, BLOCKED }

    public record BedClass(@NotNull UUID id, @NotNull String name, @NotNull UUID chargeItemId, @NotNull String chargeName,
                           @Schema(description = "Daily rate in rupees, GST included (the ROOM charge)") @NotNull String dailyRate,
                           @NotNull Boolean active, @NotNull Integer version) {}

    public record BedClassInput(@NotBlank @Size(max = 60) String name, @NotNull UUID chargeItemId, Boolean active, Integer version) {}

    public record Ward(@NotNull UUID id, @NotNull String name, String floor, @NotNull WardKind kind, @NotNull Boolean active, @NotNull Integer version,
                       @NotNull List<Bed> beds) {}

    public record WardInput(@NotBlank @Size(max = 60) String name, @Size(max = 30) String floor, @NotNull WardKind kind, Boolean active, Integer version) {}

    public record Bed(@NotNull UUID id, @NotNull UUID wardId, @NotNull String code, @NotNull UUID bedClassId, @NotNull String bedClassName,
                      @NotNull String dailyRate, @NotNull BedStatus status, @NotNull BoardState boardState, String blockedReason,
                      OffsetDateTime occupiedSince, LocalDate expectedDischargeOn, @NotNull Boolean active, @NotNull Integer version) {}

    @Schema(description = "Add beds to a ward: one code each, all of one class")
    public record NewBeds(@NotNull UUID bedClassId,
                          @NotNull @Size(min = 1, max = 60) List<@NotBlank @Pattern(regexp = "[A-Za-z0-9-]{1,12}") String> codes) {}

    public record BedChange(@NotNull UUID bedClassId, @NotNull Boolean active, @NotNull Integer version) {}

    @Schema(description = "A nurse or admin moves a bed: CLEANING to FREE when it is ready, FREE to BLOCKED (with a reason) and back")
    public record BedStatusChange(@NotNull BedStatus status, @Size(min = 3, max = 200) String reason, @NotNull Integer version) {}

    @Schema(name = "HousekeepingReason", description = "Why the bed needs cleaning")
    public enum HousekeepingReason { TRANSFER, DISCHARGE }

    @Schema(description = "A bed to clean (DEV-052): minutes waiting so far, or minutes the cleaning took once done")
    public record CleaningTask(@NotNull UUID id, @NotNull UUID bedId, @NotNull String bedCode, @NotNull String wardName, @NotNull HousekeepingReason reason,
                               @NotNull java.time.Instant requestedAt, java.time.Instant doneAt, @NotNull Integer minutes, @NotNull Integer bedVersion) {}

    public record Housekeeping(@NotNull List<CleaningTask> open, @NotNull List<CleaningTask> doneToday,
                               @Schema(description = "Average minutes from release to ready, today") Integer averageMinutesToday) {}

    public record BoardCounts(@NotNull Integer free, @NotNull Integer occupied, @NotNull Integer dischargeDue, @NotNull Integer cleaning, @NotNull Integer blocked) {}

    public record BedBoard(@NotNull LocalDate today, @NotNull BoardCounts counts, @NotNull @Valid List<Ward> wards) {}
}
