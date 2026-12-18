package in.amracare.pharmacy;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** DEV-034 the pharmacy's item master (handbook 9q). Money is sent as rupees with two decimals, e.g. "35.00". */
public final class StockDtos {
    private StockDtos() {}

    public enum ItemKind { MEDICINE, CONSUMABLE, OTHER }

    /** The unit every quantity is kept in. */
    public enum BaseUnit { TABLET, CAPSULE, BOTTLE, VIAL, AMPOULE, TUBE, SACHET, INHALER, PIECE, PAIR, ML }

    /** Schedule under the Drugs and Cosmetics Rules (H1 needs a register when dispensed, DEV-037). */
    @Schema(name = "DrugSchedule")
    public enum Schedule { NONE, G, H, H1, X }

    public enum LocationKind { STORE, DISPENSARY, WARD, QUARANTINE }

    public record Pack(@NotNull UUID id, @NotNull String name, @NotNull Integer units, String barcode, @NotNull Boolean active) {}

    public record Batch(@NotNull UUID id, @NotNull String batchNo,
                        @Schema(description = "Last day of the printed expiry month") @NotNull LocalDate expiryDate,
                        @Schema(description = "As printed, e.g. 2027-08") @NotNull String expiryMonth,
                        @Schema(description = "MRP printed on the pack, rupees") @NotNull String mrp, @NotNull UUID mrpPackId, @NotNull String mrpPackName,
                        @Schema(description = "One base unit: MRP ÷ units, rounded down to the paisa") @NotNull String unitPrice,
                        String manufacturer, @NotNull Boolean expired) {}

    public record StockItem(@NotNull UUID id, UUID drugId, @NotNull String name, @NotNull ItemKind kind, @NotNull BaseUnit baseUnit,
                            @NotNull Boolean allowLoose, @NotNull Schedule schedule, String hsnCode, @NotNull BigDecimal gstRate,
                            @NotNull Boolean active, @NotNull Integer version,
                            @Schema(description = "Smallest first") @NotNull List<Pack> packs,
                            @Schema(description = "Soonest expiry first") @NotNull List<Batch> batches) {}

    public record PackInput(@NotBlank @Size(max = 40) String name, @NotNull @Min(1) @Max(100000) Integer units,
                            @Pattern(regexp = "[0-9A-Za-z-]{4,40}") String barcode) {}

    public record PackUpdate(@NotBlank @Size(max = 40) String name, @Pattern(regexp = "[0-9A-Za-z-]{4,40}") String barcode, @NotNull Boolean active) {}

    public record StockItemInput(
        @Schema(description = "For a medicine: the medicine in the hospital's list") UUID drugId,
        @NotBlank @Size(max = 160) String name, @NotNull ItemKind kind,
        @Schema(description = "Fixed once the item exists") @NotNull BaseUnit baseUnit,
        @NotNull Boolean allowLoose, Schedule schedule, @Pattern(regexp = "[0-9]{4,8}") String hsnCode,
        @NotNull @DecimalMin("0") @DecimalMax("40") @Digits(integer = 2, fraction = 2) BigDecimal gstRate,
        @Schema(description = "When changing: false switches the item off") Boolean active,
        @Schema(description = "When changing: the version the screen showed") Integer version,
        @Schema(description = "When adding: its packs (at least one)") @Size(max = 6) List<@Valid PackInput> packs) {}

    public record BatchInput(@NotBlank @Pattern(regexp = "[0-9A-Za-z/.-]{1,30}") String batchNo,
                             @Schema(description = "Expiry month as printed, e.g. 2027-08") @NotBlank @Pattern(regexp = "20[0-9]{2}-(0[1-9]|1[0-2])") String expiry,
                             @Schema(description = "MRP printed on the pack, rupees, e.g. 35.00") @NotBlank @Pattern(regexp = "[0-9]{1,7}(\\.[0-9]{1,2})?") String mrp,
                             @NotNull UUID mrpPackId, @Size(max = 80) String manufacturer) {}

    public record ConversionPart(@Schema(description = "Empty for loose base units") String pack, @NotNull Long count) {}

    public record Conversion(@NotNull Long units, @NotNull List<ConversionPart> parts,
                             @Schema(description = "False when the item cannot be split below its smallest pack") @NotNull Boolean whole,
                             @Schema(description = "With a batch: the price of these units, rupees") String price,
                             String unitPrice) {}

    public record Location(@NotNull UUID id, @NotNull UUID facilityId, @NotNull String name, @NotNull LocationKind kind,
                           @NotNull Boolean active, @NotNull Integer version) {}

    public record LocationInput(@NotBlank @Size(max = 60) String name, @NotNull LocationKind kind, Boolean active, Integer version) {}

    public record FromMedicinesResult(@NotNull Integer added, @NotNull Integer alreadyThere) {}
}
