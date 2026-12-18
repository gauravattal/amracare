package in.amracare.clinical;

import in.amracare.opd.QueueDtos;
import in.amracare.opd.ScheduleDtos;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** DEV-029 triage vitals (handbook 9l). Units: °C, beats or breaths per minute, mmHg, %, kg, cm, mg/dL, pain 0–10. */
public final class VitalsDtos {
    private VitalsDtos() {}

    public record NewVitals(
        @NotNull UUID patientId,
        @Schema(description = "The OPD token (visit) this was taken for, if any") UUID tokenId,
        @Schema(description = "°C; the screen converts °F") @DecimalMin("30.0") @DecimalMax("45.0") @Digits(integer = 2, fraction = 1) BigDecimal temperatureC,
        @Min(20) @Max(250) Integer pulse,
        @Min(4) @Max(100) Integer respiratoryRate,
        @Min(40) @Max(300) Integer systolic,
        @Min(20) @Max(200) Integer diastolic,
        @Min(50) @Max(100) Integer spo2,
        @DecimalMin("0.30") @DecimalMax("350.00") @Digits(integer = 3, fraction = 2) BigDecimal weightKg,
        @DecimalMin("20.0") @DecimalMax("250.0") @Digits(integer = 3, fraction = 1) BigDecimal heightCm,
        @Min(10) @Max(1000) Integer glucoseMgDl,
        @Schema(description = "The glucose was taken fasting") Boolean glucoseFasting,
        @Min(0) @Max(10) Integer painScore,
        @Size(max = 500) String note) {}

    public record Reading(
        @NotNull UUID id, @NotNull UUID patientId, UUID tokenId, String sessionKey, @NotNull UUID facilityId,
        @NotNull Instant recordedAt, @NotNull String recordedBy,
        BigDecimal temperatureC, Integer pulse, Integer respiratoryRate, Integer systolic, Integer diastolic, Integer spo2,
        BigDecimal weightKg, BigDecimal heightCm, @Schema(description = "kg/m², from weight and height") BigDecimal bmi,
        Integer glucoseMgDl, Boolean glucoseFasting, Integer painScore, String note,
        @Schema(description = "Age in months when taken; the ranges depend on it") Integer ageMonths, @NotNull Boolean ageEstimated,
        @Schema(description = "Every value taken with its level, as worked out when it was recorded") @NotNull List<VitalRanges.Flag> assessment,
        @NotNull VitalRanges.Level worstLevel,
        Instant voidedAt, String voidedBy, String voidReason) {}

    public record VoidVitals(@NotBlank @Size(max = 300) String reason) {}

    public record TriageLine(
        @NotNull UUID tokenId, @NotNull Integer number, @NotNull QueueDtos.Kind kind, @NotNull QueueDtos.TokenStatus status,
        Integer ahead, @NotNull UUID patientId, @NotNull String patientName, @NotNull String patientNumber,
        @Schema(description = "MALE, FEMALE, OTHER or UNKNOWN") String sex, Integer ageYears, Integer ageMonths,
        @NotNull Boolean ageEstimated, @NotNull List<String> allergies,
        @Schema(description = "The newest reading for this visit (not entered in error)") Reading latest,
        @Schema(description = "DEV-030: the visit's note, if a visit was started") EncounterDtos.NoteState noteState) {}

    public record TriageView(@NotNull ScheduleDtos.Session session,
                             @Schema(description = "The queue's version: send it with /api/queue/next") @NotNull Integer queueVersion,
                             @Schema(description = "With the doctor, then waiting in order, then missed turns") @NotNull List<TriageLine> lines) {}
}
