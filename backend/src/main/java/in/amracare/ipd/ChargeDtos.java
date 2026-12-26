package in.amracare.ipd;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** DEV-054 in-patient charges: consumables used at the bedside. Money is rupees with two decimals. */
public final class ChargeDtos {
    private ChargeDtos() {}

    @Schema(name = "IpdChargeKind")
    public enum ChargeKind { CONSUMABLE, BED }

    /** A scan (barcode: qty packs of that pack) or an item chosen by hand (itemId: qty base units), from a stock location of the branch. */
    @Schema(name = "ConsumableUse")
    public record ConsumableUse(@NotNull UUID locationId, @Size(max = 64) String barcode, UUID itemId, @Min(1) @Max(100) int qty) {}

    @Schema(name = "ConsumableUndo")
    public record ConsumableUndo(@NotBlank @Size(min = 3, max = 200) String reason) {}

    @Schema(name = "IpdChargeLine")
    public record ChargeLine(@NotNull UUID id, @NotNull UUID groupId, @NotNull ChargeKind kind, @NotNull String description, String batchNo, String location,
                             long qtyUnits, @NotNull String amount, @NotNull String gstRate, @NotNull Instant chargedAt, @NotNull String chargedBy,
                             UUID reverses, String reason, boolean reversed, boolean canUndo,
                             @Schema(description = "Bed lines: the bed day, from 1") Integer bedDay) {}

    @Schema(name = "IpdCharges")
    public record Charges(@NotNull UUID admissionId, @NotNull String admissionNumber, @NotNull String patientName, @NotNull List<ChargeLine> lines, @NotNull String total) {}

    @Schema(name = "BedDayRule", description = "CALENDAR_DAY: every IST date from admission to discharge; TWENTY_FOUR_HOURS: every 24 hours begun; MINIMUM_STAY: whole 24 hours, and the rest when it is at least minStayHours")
    public enum Rule { CALENDAR_DAY, TWENTY_FOUR_HOURS, MINIMUM_STAY }

    @Schema(name = "IpdSetting")
    public record Setting(@NotNull Rule bedDayRule, @Min(1) @Max(23) int minStayHours, int version,
                          @Schema(description = "DEV-057: a stay is low on deposit when the money held less the charges falls below this (rupees); kept as it is when not given")
                          @jakarta.validation.constraints.Pattern(regexp = "\\d{1,7}(\\.\\d{1,2})?") String lowDeposit) {
        public Setting(Rule bedDayRule, int minStayHours, int version) { this(bedDayRule, minStayHours, version, null); }
        /** The level in paise (₹5,000 until set). */
        public long lowDepositPaise() { return lowDeposit == null ? 500_000 : new java.math.BigDecimal(lowDeposit).movePointRight(2).longValueExact(); }
    }

    @Schema(name = "BedsideItem")
    public record BedsideItem(@NotNull UUID itemId, @NotNull String name, @NotNull String baseUnit, long available, @NotNull String unitPrice) {}
}
