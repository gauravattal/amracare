package in.amracare.payroll;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.*;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** DEV-078 attendance from the phone (handbook 9bc). */
public final class AttendanceDtos {
    private AttendanceDtos() {}

    @Schema(name = "AttendanceSetting", description = "Where the branch is, how near a punch must be, and whether a selfie is needed")
    public record Setting(String latitude, String longitude, @NotNull Integer radiusM, @NotNull Integer maxAccuracyM, @NotNull Boolean selfieRequired,
                          @NotNull Integer version) {}

    @Schema(name = "SaveAttendanceSetting")
    public record SaveSetting(@NotNull @DecimalMin("-90") @DecimalMax("90") java.math.BigDecimal latitude, @NotNull @DecimalMin("-180") @DecimalMax("180") java.math.BigDecimal longitude,
                              @NotNull @Min(30) @Max(2000) Integer radiusM, @NotNull @Min(10) @Max(1000) Integer maxAccuracyM, @NotNull Boolean selfieRequired,
                              @NotNull Integer version) {}

    @Schema(name = "AttendanceStatus")
    public enum Status { OPEN, CLOSED, FLAGGED, CONFIRMED }

    @Schema(name = "AttendancePunch")
    public record Punch(@NotNull UUID id, @NotNull String kind, @NotNull Instant at, @NotNull Integer distanceM, @NotNull Integer accuracyM,
                        @NotNull Boolean selfie, @Schema(description = "Erased after 90 days") Boolean selfieErased) {}

    @Schema(name = "AttendanceDay", description = "A check-in and its check-out; the day is the matched duty's day (EC-51)")
    public record Day(@NotNull UUID id, @NotNull UUID staffId, @NotNull String staffName, @NotNull LocalDate day, UUID dutyId, String dutyText,
                      @NotNull Instant inAt, @NotNull Instant expectedEnd, Instant outAt, @NotNull Status status, Instant flaggedAt,
                      @NotNull @Schema(description = "Worked minutes: check-in to check-out, or as the supervisor confirmed") Integer minutes,
                      String confirmedName, String confirmNote, @NotNull List<Punch> punches) {}

    @Schema(name = "MyAttendance", description = "The signed-in person's state for checking in or out")
    public record Mine(@NotNull Boolean onStaff, Day open, @NotNull Boolean selfieRequired, @NotNull Boolean placeSet, @NotNull List<Day> recent) {}

    @Schema(name = "ConfirmAttendance", description = "EC-52: the supervisor confirms the hours of a flagged day")
    public record Confirm(@NotNull Instant outAt, @NotNull @Size(min = 2, max = 200) String note) {}
}
