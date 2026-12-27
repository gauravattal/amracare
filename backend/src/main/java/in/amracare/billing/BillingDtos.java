package in.amracare.billing;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** DEV-040 charge master and OPD bills (handbook 9w). Money is rupees as text with two decimals; prices include GST. */
public final class BillingDtos {
    private BillingDtos() {}

    static final String RUPEES = "[0-9]{1,8}(\\.[0-9]{1,2})?";

    @Schema(name = "ChargeKind")
    public enum Kind { CONSULTATION, PROCEDURE, LAB, ROOM, OTHER }

    @Schema(name = "TaxCategory", description = "EXEMPT for most healthcare services; GST_5/12/18 for taxable sales")
    public enum TaxCategory { EXEMPT, GST_5, GST_12, GST_18;
        public java.math.BigDecimal rate() { return switch (this) { case EXEMPT -> java.math.BigDecimal.ZERO; case GST_5 -> java.math.BigDecimal.valueOf(5);
            case GST_12 -> java.math.BigDecimal.valueOf(12); case GST_18 -> java.math.BigDecimal.valueOf(18); }; }
    }

    public record ChargeItem(@NotNull UUID id, @NotNull String code, @NotNull String name, @NotNull Kind kind,
                             @Schema(description = "GST included") @NotNull String price, @NotNull TaxCategory taxCategory, String sacCode,
                             @NotNull Boolean active, @NotNull Integer version) {}

    public record ChargeInput(@NotBlank @Pattern(regexp = "[A-Za-z0-9-]{2,20}") String code, @NotBlank @Size(max = 120) String name, @NotNull Kind kind,
                              @NotBlank @Pattern(regexp = RUPEES) String price, @NotNull TaxCategory taxCategory,
                              @Pattern(regexp = "[0-9]{4,8}") String sacCode, Boolean active, Integer version) {}

    public record StarterResult(@NotNull Integer added, @NotNull Integer alreadyThere) {}

    @Schema(name = "BillStatus")
    public enum Status { DRAFT, FINAL, CANCELLED }

    @Schema(name = "BillLineSource")
    public enum Source { CHARGE, DISPENSE, IPD }

    public record BillLine(@NotNull UUID id, @NotNull Integer lineNo, @NotNull Source source, UUID chargeItemId, UUID dispensationLineId,
                           @NotNull String description, String hsnSac, @NotNull Integer qty, @NotNull String unitPrice, @NotNull String discount,
                           @NotNull String amount, @NotNull String taxRate, @NotNull String taxable, @NotNull String cgst, @NotNull String sgst,
                           @Schema(description = "DEV-060: the payer does not pay this line") boolean patientOnly,
                           @Schema(description = "DEV-075: the doctor who earns this line") UUID doctorId, String doctorName) {}

    @Schema(name = "BillPayerShare", description = "DEV-060: what the payer pays on a final in-patient bill; the patient owes the rest")
    public record PayerShare(@NotNull UUID payerId, @NotNull String payerName, @NotNull String approved, @NotNull String patientOnly,
                             @NotNull String amount, @NotNull String patientShare) {}

    public record TaxRow(@NotNull String rate, @NotNull String taxable, @NotNull String cgst, @NotNull String sgst, @NotNull String amount) {}

    public record Bill(@NotNull UUID id, @NotNull UUID patientId, @NotNull String patientName, String patientNumber, @NotNull Status status,
                       @Schema(description = "Given when finalised") String number, @NotNull List<BillLine> lines, @NotNull List<TaxRow> taxSummary,
                       @NotNull String total, @NotNull String roundOff, @NotNull String payable, @NotNull Instant createdAt, @NotNull String createdName,
                       Instant finalisedAt, String finalisedName, Instant cancelledAt, String cancelledName, String cancelReason, @NotNull Integer version,
                       @Schema(description = "DEV-060: the stay this is the final bill of") UUID admissionId,
                       @Schema(description = "DEV-060: the payer's share, once finalised with one") PayerShare payerShare) {}

    public record NewBill(@NotNull UUID patientId) {}

    public record AddCharge(@NotNull UUID chargeItemId, @NotNull @Min(1) @Max(1000) Integer qty,
                            @Schema(description = "Rupees off this line (BILL_DISCOUNT)") @Pattern(regexp = RUPEES) String discount,
                            @NotNull Integer version,
                            @Schema(description = "DEV-075: the doctor who earns this line, for payouts") UUID doctorId) {}

    public record AddDispensed(@NotNull @Size(min = 1, max = 100) List<@NotNull UUID> dispensationLineIds, @NotNull Integer version) {}

    public record RemoveLine(@NotNull Integer version) {}

    public record Finalise(@NotNull Integer version) {}

    public record CancelBill(@NotBlank @Size(max = 300) String reason, @NotNull Integer version) {}

    public record Unbilled(@NotNull UUID dispensationLineId, @NotNull String dispensationNumber, @NotNull Instant dispensedAt, @NotNull String itemName,
                           @NotNull String batchNo, @NotNull Long qty, @NotNull String unit, @NotNull String price, @NotNull String gstRate) {}
}
