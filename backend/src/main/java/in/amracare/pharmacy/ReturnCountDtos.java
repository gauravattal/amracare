package in.amracare.pharmacy;

import in.amracare.pharmacy.StockDtos.BaseUnit;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** DEV-038 returns with credit notes (EC-28) and stock counts (EC-29), handbook 9u. Quantities are base units. */
public final class ReturnCountDtos {
    private ReturnCountDtos() {}

    public record PharmacySetting(@Schema(description = "Days after dispensing in which sealed packs may be returned") @NotNull @Min(0) @Max(90) Integer returnWindowDays,
                                  @Schema(description = "DEV-039: days before expiry when a batch is listed as expiring (90 when left out)") @Min(7) @Max(365) Integer expiryAlertDays) {}

    public record ReturnableLine(@NotNull UUID dispensationLineId, @NotNull UUID itemId, @NotNull String itemName, @NotNull UUID batchId,
                                 @NotNull String batchNo, @NotNull String expiryMonth, @NotNull BaseUnit baseUnit, @NotNull Long qty,
                                 @NotNull Long returned, @NotNull String price,
                                 @Schema(description = "Returns must be a multiple of this (a sealed pack)") @NotNull Integer sealedPackUnits,
                                 @NotNull String sealedPackName,
                                 @Schema(description = "False when the batch has expired or was recalled") @NotNull Boolean restockable) {}

    public record Returnable(@NotNull UUID dispensationId, @NotNull String number, @NotNull Instant dispensedAt, String patientName,
                             @NotNull LocalDate lastReturnDay, @NotNull Boolean withinWindow, @NotNull List<ReturnableLine> lines) {}

    public record ReturnLineInput(@NotNull UUID dispensationLineId, @NotNull @Min(1) @Max(1_000_000) Long qty) {}

    public record ReturnInput(@NotNull UUID dispensationId, @Schema(description = "Where the packs go back; the dispensing location when left out") UUID locationId,
                              @NotBlank @Size(max = 300) String reason, @NotNull @Size(min = 1, max = 30) List<@Valid ReturnLineInput> lines) {}

    public record ReturnedLine(@NotNull String itemName, @NotNull String batchNo, @NotNull Long qty, @NotNull String credit) {}

    public record CreditNote(@NotNull UUID id, @NotNull String number, @NotNull UUID dispensationId, @NotNull String dispensationNumber, String patientName,
                             @NotNull String locationName, @NotNull String credit, @NotNull String reason, @NotNull Instant returnedAt,
                             @NotNull String returnedName, @NotNull List<ReturnedLine> lines) {}

    @Schema(name = "StockCountStatus")
    public enum CountStatus { OPEN, SUBMITTED, APPROVED, REJECTED, CANCELLED }

    public record CountLine(@NotNull UUID id, @NotNull UUID itemId, @NotNull String itemName, @NotNull UUID batchId, @NotNull String batchNo,
                            @NotNull String expiryMonth, @NotNull BaseUnit baseUnit,
                            @Schema(description = "Hidden while the count is open (a blind count)") Long expected, Long counted,
                            @Schema(description = "counted − expected, once submitted") Long difference) {}

    public record StockCount(@NotNull UUID id, @NotNull UUID locationId, @NotNull String locationName, @NotNull CountStatus status,
                             @NotNull Instant startedAt, @NotNull String startedName, Instant submittedAt, String submittedName,
                             Instant decidedAt, String decidedName, String decisionNote, @NotNull Integer version, @NotNull List<CountLine> lines) {}

    public record StartCount(@NotNull UUID locationId) {}

    public record CountEntry(@Schema(description = "A line of the count") UUID lineId,
                             @Schema(description = "Or a batch found that was not on the list") UUID batchId,
                             @NotNull @Min(0) @Max(10_000_000) Long counted) {}

    public record CountEntries(@NotNull @Size(min = 1, max = 500) List<@Valid CountEntry> entries) {}

    public record CountVersion(@NotNull Integer version) {}

    public record CountDecision(@NotNull Boolean approve, @Size(max = 300) String note, @NotNull Integer version) {}
}
