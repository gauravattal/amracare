package in.amracare.pharmacy;

import in.amracare.pharmacy.StockDtos.BaseUnit;
import in.amracare.pharmacy.StockDtos.ConversionPart;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.*;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** DEV-036 stock balances and the stock ledger (handbook 9r). Quantities are base units. */
public final class LedgerDtos {
    private LedgerDtos() {}

    @Schema(name = "StockMovementKind")
    public enum Kind { RECEIPT, ISSUE, DISPENSE, RETURN, ADJUSTMENT, TRANSFER_OUT, TRANSFER_IN, WRITE_OFF, PENDING_SETTLED }

    public record ReceiveStock(@NotNull UUID locationId, @NotNull UUID batchId, @NotNull @Min(1) @Max(10_000_000) Long qty,
                               @Schema(description = "Cost of one base unit, rupees, e.g. 3.2500") @Pattern(regexp = "[0-9]{1,8}(\\.[0-9]{1,4})?") String unitCost,
                               @Schema(description = "e.g. Opening stock") @NotBlank @Size(max = 300) String reason) {}

    public record IssueStock(@NotNull UUID locationId, @NotNull UUID itemId,
                             @Schema(description = "A batch to take from; leave out to take the soonest-expiring batches first") UUID batchId,
                             @NotNull @Min(1) @Max(10_000_000) Long qty, @Size(max = 300) String reason) {}

    public record AdjustStock(@NotNull UUID locationId, @NotNull UUID batchId,
                              @Schema(description = "Units to add (positive) or take away (negative)") @NotNull @Min(-10_000_000) @Max(10_000_000) Long delta,
                              @NotBlank @Size(max = 300) String reason) {}

    public record TransferStock(@NotNull UUID fromLocationId, @NotNull UUID toLocationId, @NotNull UUID batchId,
                                @NotNull @Min(1) @Max(10_000_000) Long qty, @Size(max = 300) String reason) {}

    public record EmergencyIssue(@NotNull UUID locationId, @NotNull UUID itemId, @NotNull @Min(1) @Max(1_000_000) Long qty,
                                 @NotBlank @Size(max = 300) String reason, UUID patientId) {}

    public record Movement(@NotNull UUID id, @NotNull Instant at, @NotNull Kind kind, @NotNull UUID itemId, @NotNull String itemName,
                           @NotNull UUID batchId, @NotNull String batchNo, @NotNull UUID locationId, @NotNull String locationName,
                           @NotNull Long qty, @NotNull Long balanceAfter, String unitCost, String reason, String refType, UUID refId,
                           @NotNull String byName) {}

    public record StockResult(@NotNull UUID groupId, @NotNull List<Movement> movements,
                              @Schema(description = "EC-30: units that were not in stock and wait as a pending issue") @NotNull Long pendingQty,
                              UUID pendingId) {}

    public record Balance(@NotNull UUID locationId, @NotNull String locationName, @NotNull UUID itemId, @NotNull String itemName,
                          @NotNull BaseUnit baseUnit, @NotNull UUID batchId, @NotNull String batchNo, @NotNull LocalDate expiryDate,
                          @NotNull Boolean expired, @NotNull Long qty, @NotNull List<ConversionPart> parts, @NotNull String mrp,
                          @NotNull String mrpPackName, @NotNull String unitPrice,
                          @Schema(description = "DEV-037: the batch was recalled") @NotNull Boolean recalled,
                          @Schema(description = "DEV-037: held in the branch's quarantine location") @NotNull Boolean quarantine) {}

    public record Pending(@NotNull UUID id, @NotNull UUID locationId, @NotNull String locationName, @NotNull UUID itemId,
                          @NotNull String itemName, @NotNull Long qty, @NotNull String reason, UUID patientId, @NotNull Instant flaggedAt,
                          @NotNull String flaggedName, Instant settledAt) {}
}
