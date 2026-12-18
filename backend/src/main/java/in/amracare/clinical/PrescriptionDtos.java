package in.amracare.clinical;

import in.amracare.clinical.PrescriptionChecks.Frequency;
import in.amracare.clinical.PrescriptionChecks.Issue;
import in.amracare.formulary.DrugDtos.DoseUnit;
import in.amracare.formulary.DrugDtos.Route;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** DEV-031 prescriptions (handbook 9n). */
public final class PrescriptionDtos {
    private PrescriptionDtos() {}

    @Schema(name = "RxTiming")
    public enum Timing { AFTER_FOOD, BEFORE_FOOD, ANY }

    @Schema(name = "RxStatus")
    public enum RxStatus { DRAFT, SIGNED }

    /** DRAFT: never signed; SIGNED: signed once; REVISED: signed again after a change (EC-19). */
    @Schema(name = "RxState")
    public enum RxState { DRAFT, SIGNED, REVISED }

    public record RxItemInput(
        @NotNull UUID drugId,
        @Schema(description = "In the medicine's dose unit (tablets, ml, mg…)") @NotNull @DecimalMin("0.001") @Digits(integer = 7, fraction = 3) BigDecimal dose,
        @NotNull Frequency frequency,
        @Schema(description = "Days; leave out to continue until told") @Min(1) @Max(365) Integer durationDays,
        @Schema(description = "Default: the medicine's usual route") Route route,
        @Schema(description = "Default: ANY") Timing timing,
        @Size(max = 300) String instructions,
        @Schema(description = "EC-17/EC-18: why a hard stop is overridden; needed to sign") @Size(max = 300) String overrideReason) {}

    public record RxCheckRequest(@NotNull @Size(max = 30) List<@Valid @NotNull RxItemInput> items) {}

    public record SaveRx(
        @NotNull @Size(min = 1, max = 30) List<@Valid @NotNull RxItemInput> items,
        @Schema(description = "Sign now; a signed prescription is locked and later changes are new signed versions") Boolean sign,
        @Schema(description = "Needed to change a signed prescription (EC-19)") @Size(max = 500) String reason,
        @Schema(description = "The newest version the screen showed (0 for none)") @NotNull @Min(0) Integer baseVersion) {}

    public record RxCheckedLine(@NotNull Integer line, @NotNull UUID drugId, @NotNull String drugName, @NotNull DoseUnit doseUnit,
                                @NotNull List<Issue> issues,
                                @Schema(description = "A hard stop without an override reason: signing is refused") @NotNull Boolean needsOverride) {}

    public record RxCheckResult(
        @Schema(description = "The weight the checks used (vitals in the last 30 days)") BigDecimal weightKg, Instant weightAt,
        Integer ageMonths, @NotNull List<String> allergies, @NotNull List<RxCheckedLine> lines) {}

    public record RxItem(@NotNull Integer line, @NotNull UUID drugId, @NotNull String drugName, @NotNull String form, @NotNull String strength,
                         @NotNull List<String> ingredients, @NotNull BigDecimal dose, @NotNull DoseUnit doseUnit, @NotNull Frequency frequency,
                         Integer durationDays, @NotNull Route route, @NotNull Timing timing, String instructions,
                         @Schema(description = "What the checks found when this version was saved") @NotNull List<Issue> issues,
                         String overrideReason) {}

    public record RxVersion(@NotNull Integer version, @NotNull RxStatus status, @NotNull Instant writtenAt, @NotNull String writtenBy,
                            @NotNull String writtenByName, String reason, BigDecimal weightKg, Instant weightAt, Integer ageMonths,
                            @NotNull List<RxItem> items) {}

    public record Prescription(@NotNull UUID id, @NotNull UUID encounterId, @NotNull UUID patientId, @NotNull UUID facilityId,
                               @NotNull RxState state,
                               @Schema(description = "The newest version") @NotNull RxVersion current,
                               @Schema(description = "The newest signed version (the one in force)") RxVersion signed,
                               @Schema(description = "All versions, newest first") @NotNull List<RxVersion> versions,
                               @Schema(description = "Saving now needs a reason (it was signed)") @NotNull Boolean reasonNeeded) {}

    /** DEV-032: a link to the prescription PDF sent to the patient. */
    public record RxShare(@NotNull Integer version, @NotNull String language, @NotNull Instant sentAt,
                          @Schema(description = "'system' for the automatic send after signing, else the staff member") @NotNull String sentBy,
                          @NotNull Instant expiresAt,
                          @Schema(description = "The message's status: queued, sent, delivered, read, failed, skipped_no_app…") String messageStatus) {}
}
