package in.amracare.ipd;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** DEV-058 in-patient packages and overruns (handbook 9ar). Money is rupees with two decimals. */
public final class PackageDtos {
    private PackageDtos() {}

    @Schema(name = "PackageItem")
    public record Item(@NotNull UUID itemId, @Min(1) @Max(100_000) long units, String itemName) {}

    @Schema(name = "PackageInput", description = "Create a package (new code) or change it (its code and version)")
    public record Input(@NotBlank @Pattern(regexp = "[A-Z0-9-]{2,20}") String code, @NotBlank @Size(min = 2, max = 120) String name,
                        @NotBlank @Pattern(regexp = "\\d{1,8}(\\.\\d{1,2})?") String price,
                        @NotBlank @Pattern(regexp = "EXEMPT|GST_5|GST_12|GST_18") String taxCategory, @Pattern(regexp = "[0-9]{4,8}") String sacCode,
                        @Min(0) @Max(365) int bedDays, @NotNull @Size(max = 20) List<UUID> bedClassIds,
                        @NotBlank @Pattern(regexp = "\\d{1,8}(\\.\\d{1,2})?") String consumableAllowance,
                        @NotNull @Size(max = 50) List<@Valid Item> items, Boolean active, Integer version) {}

    @Schema(name = "IpdPackage")
    public record Package(@NotNull UUID id, @NotNull String code, @NotNull String name, @NotNull String price, @NotNull String taxCategory, String sacCode,
                          int bedDays, @NotNull List<UUID> bedClassIds, @NotNull List<String> bedClassNames, @NotNull String consumableAllowance,
                          @NotNull List<Item> items, boolean active, int version) {}

    @Schema(name = "ApplyPackage")
    public record Apply(@NotNull UUID packageId) {}

    @Schema(name = "AbsorbCharge")
    public record Absorb(@NotBlank @Size(min = 3, max = 200) String reason) {}

    @Schema(name = "OutsideLine", description = "A charge line, or the part of one, outside the package")
    public record Outside(@NotNull UUID chargeId, @NotNull String description, @NotNull String amount, @NotNull String outside, boolean absorbed,
                          String absorbedReason, String absorbedBy) {}

    @Schema(name = "StayPackage", description = "The package on the stay, what it covers so far and what lies outside it")
    public record Stay(@NotNull UUID packageId, @NotNull String code, @NotNull String name, @NotNull String price, int bedDays, @NotNull String consumableAllowance,
                       @NotNull String covered, @NotNull String outside, @NotNull String absorbed, @NotNull List<Outside> lines,
                       @NotNull Instant appliedAt, @NotNull String appliedBy) {}
}
