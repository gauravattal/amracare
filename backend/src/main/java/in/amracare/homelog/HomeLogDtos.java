package in.amracare.homelog;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** DEV-092 home readings (handbook 9bi). */
public final class HomeLogDtos {
    private HomeLogDtos() {}

    @Schema(name = "HomeReadingKind")
    public enum Kind { BP, SUGAR }

    @Schema(name = "GlucoseWhen")
    public enum GlucoseWhen { FASTING, AFTER_MEAL, RANDOM }

    @Schema(name = "HomeReadingLevel", description = "Against the usual adult targets: OK, HIGH (BP 140/90 or more; fasting sugar 126+, after a meal or random 200+), LOW (BP under 90/60; sugar under 70)")
    public enum Level { OK, HIGH, LOW }

    @Schema(name = "NewHomeReading", description = "BP: systolic and diastolic (pulse optional); SUGAR: glucose and when. Measured in the last 30 days, not in the future")
    public record NewReading(@NotNull Kind kind, @Min(60) @Max(260) Integer systolic, @Min(30) @Max(160) Integer diastolic, @Min(30) @Max(220) Integer pulse,
                             @Min(20) @Max(600) Integer glucoseMgDl, GlucoseWhen glucoseWhen, @NotNull Instant measuredAt, @Size(max = 200) String note) {}

    @Schema(name = "HomeReading")
    public record Reading(@NotNull UUID id, @NotNull Kind kind, Integer systolic, Integer diastolic, Integer pulse, Integer glucoseMgDl, GlucoseWhen glucoseWhen,
                          @NotNull Instant measuredAt, String note, @NotNull Level level) {}

    @Schema(name = "HomeTrend", description = "For the doctor: the readings of the last days, and averages of the last 7 and 30 days")
    public record Trend(@NotNull Integer days, @NotNull List<Reading> readings, Integer bpCount7, String bpAverage7, String bpAverage30, Integer bpHigh30,
                        String fastingAverage30, Integer sugarHigh30, Instant lastAt) {}
}
