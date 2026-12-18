package in.amracare.formulary;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** DEV-031 medicine list (handbook 9n). */
public final class DrugDtos {
    private DrugDtos() {}

    public enum DrugForm { TABLET, CAPSULE, SYRUP, DROPS, INJECTION, INHALER, CREAM, SACHET, OTHER }

    /** The unit a dose is written in. TABLET, CAPSULE, ML, SACHET, PUFF and DROP doses turn into mg with mgPerUnit; MG is mg. */
    public enum DoseUnit { TABLET, CAPSULE, ML, MG, DROP, PUFF, SACHET, APPLICATION, UNIT }

    public enum Route { ORAL, IV, IM, SC, TOPICAL, INHALED, EYE, EAR, NASAL, RECTAL, OTHER }

    public record Drug(
        @NotNull UUID id, @NotNull String genericName, String brandName, @NotNull DrugForm form, @NotNull String strength,
        @NotNull DoseUnit doseUnit, @Schema(description = "mg of the first ingredient in one dose unit") BigDecimal mgPerUnit,
        @NotNull List<String> ingredients, @NotNull List<String> classes,
        @Schema(description = "Children (under 18): usual total mg per kg per day, lowest") BigDecimal childMgPerKgDayMin,
        @Schema(description = "Children (under 18): usual total mg per kg per day, highest") BigDecimal childMgPerKgDayMax,
        @Schema(description = "Most mg in a day for anyone") BigDecimal adultMaxMgDay,
        @NotNull Route defaultRoute, @NotNull Boolean active, @NotNull Integer version,
        @Schema(description = "How the drug reads on a prescription, e.g. \"Amoxicillin (Mox) 500 mg capsule\"") @NotNull String label) {}

    public record DrugInput(
        @NotBlank @Size(max = 120) String genericName, @Size(max = 120) String brandName, @NotNull DrugForm form,
        @NotBlank @Size(max = 60) String strength, @NotNull DoseUnit doseUnit,
        @DecimalMin(value = "0.001") @Digits(integer = 7, fraction = 3) BigDecimal mgPerUnit,
        @Schema(description = "Lower-cased on save; the generic name is used when empty") @Size(max = 10) List<@NotBlank @Size(max = 60) String> ingredients,
        @Size(max = 10) List<@NotBlank @Size(max = 60) String> classes,
        @DecimalMin(value = "0.001") @Digits(integer = 5, fraction = 3) BigDecimal childMgPerKgDayMin,
        @DecimalMin(value = "0.001") @Digits(integer = 5, fraction = 3) BigDecimal childMgPerKgDayMax,
        @DecimalMin(value = "0.01") @Digits(integer = 8, fraction = 2) BigDecimal adultMaxMgDay,
        Route defaultRoute,
        @Schema(description = "Leave out when adding; false switches the drug off (it is never deleted)") Boolean active,
        @Schema(description = "When changing: the version the screen showed") Integer version) {}

    public record StarterResult(@NotNull Integer added, @NotNull Integer alreadyThere) {}
}
