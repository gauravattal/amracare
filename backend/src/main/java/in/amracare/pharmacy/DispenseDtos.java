package in.amracare.pharmacy;

import in.amracare.pharmacy.StockDtos.BaseUnit;
import in.amracare.pharmacy.StockDtos.ConversionPart;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** DEV-037 dispensing, recalls, quarantine, write-offs and the Schedule H1 register (handbook 9t). Quantities are base units. */
public final class DispenseDtos {
    private DispenseDtos() {}

    public record RxLine(@NotNull Integer line, @NotNull UUID drugId, @NotNull String drugName, @NotNull String form, @NotNull String strength,
                         @NotNull BigDecimal dose, @NotNull String doseUnit, @NotNull String frequency, Integer durationDays, String instructions,
                         @Schema(description = "The stock item for this medicine, if the pharmacy has one") UUID stockItemId, String stockItemName,
                         BaseUnit baseUnit, Boolean allowLoose,
                         @Schema(description = "Units for the whole course when it can be worked out (tablets and capsules with a duration)") Long suggestedQty,
                         @Schema(description = "Units already given for this line, all versions") @NotNull Long dispensedQty) {}

    public record RxToDispense(@NotNull UUID prescriptionId, @NotNull Integer version, @NotNull Instant signedAt, String reason, @NotNull UUID patientId,
                               @NotNull String patientName, String patientNumber, @NotNull String doctorName,
                               @Schema(description = "The newest version anything was dispensed for") Integer dispensedVersion,
                               @Schema(description = "EC-19: changed after it was dispensed; check before giving more") @NotNull Boolean changedAfterDispensing,
                               @NotNull List<RxLine> lines) {}

    public record DispenseLineInput(@Schema(description = "The prescription line this fills") @Min(1) @Max(30) Integer rxLine,
                                    @NotNull UUID itemId,
                                    @Schema(description = "The scanned or chosen batch; leave out for the soonest expiry") UUID batchId,
                                    @NotNull @Min(1) @Max(1_000_000) Long qty,
                                    @Schema(description = "Needed when the item is not the prescribed medicine") @Size(max = 300) String substitutionReason) {}

    public record DispenseInput(UUID prescriptionId, @Min(1) Integer version, @NotNull UUID locationId,
                                @NotNull @Size(min = 1, max = 30) List<@Valid DispenseLineInput> lines) {}

    public record DispensedLine(@NotNull Integer lineNo, Integer rxLine, @NotNull UUID itemId, @NotNull String itemName, @NotNull String schedule,
                                @NotNull UUID batchId, @NotNull String batchNo, @NotNull String expiryMonth, @NotNull Long qty,
                                @NotNull List<ConversionPart> parts, @NotNull String price, String substitutedFor, String substitutionReason) {}

    public record Dispensation(@NotNull UUID id, @NotNull String number, UUID prescriptionId, Integer version, String patientName,
                               @NotNull String locationName, @NotNull String total, @NotNull Instant dispensedAt, @NotNull String dispensedName,
                               @NotNull List<DispensedLine> lines) {}

    public record Alert(@NotNull UUID id, @NotNull UUID prescriptionId, @NotNull String patientName, @NotNull Integer newVersion,
                        @NotNull Integer dispensedVersion, String reason, @NotNull Instant createdAt) {}

    public record ResolveAlert(@NotBlank @Size(max = 300) String note) {}

    public record H1Row(@NotNull LocalDate date, @NotNull String number, @NotNull String patientName, String patientNumber,
                        @NotNull String doctorName, String doctorRegNo, @NotNull String itemName, @NotNull String batchNo, @NotNull Long qty) {}

    public record RecallInput(@NotBlank @Size(max = 300) String reason) {}

    public record QuarantineResult(@NotNull Integer batches, @NotNull Long units) {}

    @Schema(name = "WriteOffStatus")
    public enum WriteOffStatus { PENDING, APPROVED, REJECTED }

    public record WriteOffInput(@NotNull UUID locationId, @NotNull UUID batchId, @NotNull @Min(1) @Max(10_000_000) Long qty,
                                @NotBlank @Size(max = 300) String reason) {}

    public record WriteOffDecision(@NotNull Boolean approve, @Size(max = 300) String note) {}

    public record WriteOff(@NotNull UUID id, @NotNull UUID locationId, @NotNull String locationName, @NotNull UUID itemId, @NotNull String itemName,
                           @NotNull UUID batchId, @NotNull String batchNo, @NotNull Long qty, @NotNull String reason, @NotNull Instant requestedAt,
                           @NotNull String requestedName, @NotNull WriteOffStatus status, Instant decidedAt, String decidedName, String decisionNote) {}
}
