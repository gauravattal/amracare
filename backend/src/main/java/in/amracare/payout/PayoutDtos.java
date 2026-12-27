package in.amracare.payout;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** DEV-075 payout rules and payout lines (handbook 9az). Money is rupees as text ("1500.00"). */
public final class PayoutDtos {
    private PayoutDtos() {}

    static final String RUPEES = "^\\d{1,9}(\\.\\d{1,2})?$";
    static final String PERCENT = "^(100(\\.0{1,2})?|\\d{1,2}(\\.\\d{1,2})?)$";
    static final String MONTH = "^\\d{4}-(0[1-9]|1[0-2])$";

    @Schema(name = "PayoutMethod", description = "PERCENT of the line before GST; FIXED per unit; PER_VISIT once per bill and doctor; NONE pays nothing")
    public enum Method { PERCENT, FIXED, PER_VISIT, NONE }

    @Schema(name = "PayoutChargeKind")
    public enum ChargeKind { CONSULTATION, PROCEDURE, LAB, ROOM, OTHER }

    @Schema(name = "PayoutRule", description = "A payout rule; the most specific one in force on the day a bill is finalised applies")
    public record Rule(@NotNull UUID id, UUID doctorId, String doctorName, UUID chargeItemId, String chargeItemName, ChargeKind chargeKind,
                       @NotNull Method method, @Schema(description = "PERCENT: e.g. \"40.00\"") String percent,
                       @Schema(description = "FIXED and PER_VISIT: rupees") String amount, @NotNull LocalDate effectiveFrom, String note,
                       @NotNull String createdName, @NotNull Instant createdAt,
                       @NotNull @Schema(description = "The latest rule for its scope that has started (later ones replace it from their date)") Boolean current) {}

    @Schema(name = "NewPayoutRule")
    public record NewRule(UUID doctorId, UUID chargeItemId, ChargeKind chargeKind, @NotNull Method method,
                          @Pattern(regexp = PERCENT) String percent, @Pattern(regexp = RUPEES) String amount, @NotNull LocalDate effectiveFrom,
                          @Size(max = 200) String note) {}

    @Schema(name = "PayoutLine", description = "What a doctor earned (or gave back, negative) on a bill in a month")
    public record Line(@NotNull UUID id, @NotNull UUID doctorId, @NotNull String doctorName, @NotNull UUID billId, @NotNull String billNumber,
                       @NotNull String description, @NotNull Method method, @NotNull @Schema(description = "What the line earns when the bill is paid in full") String full,
                       @NotNull String amount, @NotNull @Schema(description = "Money on the bill when written") String received, @NotNull String payable,
                       @NotNull Instant createdAt) {}

    @Schema(name = "PayoutDoctorTotal")
    public record DoctorTotal(@NotNull UUID doctorId, @NotNull String doctorName, @NotNull Integer lines, @NotNull String earned,
                              @NotNull @Schema(description = "Given back this month, as a positive amount") String reversed, @NotNull String net) {}

    @Schema(name = "PayoutMonth", description = "A month's payout lines; a closed month never changes")
    public record Month(@NotNull String month, @NotNull Boolean closed, Instant closedAt, String closedName, @NotNull Boolean canClose,
                        @NotNull String total, @NotNull List<DoctorTotal> doctors, @NotNull List<Line> lines) {}

    @Schema(name = "PayoutMonthSummary")
    public record MonthSummary(@NotNull String month, @NotNull Boolean closed, Instant closedAt, String closedName, @NotNull String total) {}

    @Schema(name = "ClosePayoutMonth")
    public record Close(@NotNull @Pattern(regexp = "^-?" + "\\d{1,9}(\\.\\d{1,2})?$") @Schema(description = "The total the owner saw; refused if it changed") String total) {}
}
