package in.amracare.pharmacy;

import in.amracare.pharmacy.StockDtos.BaseUnit;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.*;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** DEV-039 reorder levels, the reorder list and stock alerts (handbook 9v). Quantities are base units. */
public final class ReorderDtos {
    private ReorderDtos() {}

    public record LevelInput(@Schema(description = "Alert and reorder at or below this; 0 switches the level off") @NotNull @Min(0) @Max(10_000_000) Long minUnits,
                             @Schema(description = "Order up to this") @NotNull @Min(0) @Max(10_000_000) Long targetUnits,
                             @Schema(description = "The pack suppliers sell, for the order quantity") @NotNull UUID orderPackId) {}

    public record Level(@NotNull UUID itemId, @NotNull String itemName, @NotNull BaseUnit baseUnit, @NotNull Long minUnits, @NotNull Long targetUnits,
                        @NotNull UUID orderPackId, @NotNull String orderPackName, @NotNull Integer orderPackUnits) {}

    public record ReorderLine(@NotNull UUID itemId, @NotNull String itemName, @NotNull BaseUnit baseUnit,
                              @Schema(description = "Usable stock at the branch: not expired, not recalled, not in quarantine") @NotNull Long onHand,
                              @NotNull Long minUnits, @NotNull Long targetUnits, @NotNull UUID orderPackId, @NotNull String orderPackName,
                              @NotNull Integer orderPackUnits, @Schema(description = "Packs to order to reach the target, rounded up") @NotNull Integer orderPacks,
                              @Schema(description = "Units given out or used in the last 30 days") @NotNull Long used30Days,
                              @Schema(description = "The rate of one pack at the last goods receipt, before GST") String lastRate) {}

    public record ReorderGroup(@Schema(description = "The supplier of the last goods receipt of these items; empty when never bought") UUID supplierId,
                               String supplierName, String supplierPhone, @NotNull List<ReorderLine> lines) {}

    public record LowStock(@NotNull UUID itemId, @NotNull String itemName, @NotNull BaseUnit baseUnit, @NotNull Long onHand, @NotNull Long minUnits) {}

    public record ExpiryAlert(@NotNull UUID itemId, @NotNull String itemName, @NotNull UUID batchId, @NotNull String batchNo, @NotNull LocalDate expiryDate,
                              @Schema(description = "Negative when already expired") @NotNull Long daysLeft, @NotNull UUID locationId,
                              @NotNull String locationName, @NotNull Long qty, @NotNull BaseUnit baseUnit) {}

    public record Alerts(@NotNull Integer expiryAlertDays, @NotNull List<LowStock> lowStock,
                         @Schema(description = "Batches expiring within the alert days, soonest first") @NotNull List<ExpiryAlert> expiring,
                         @Schema(description = "Expired batches still outside quarantine") @NotNull List<ExpiryAlert> expired) {}
}
