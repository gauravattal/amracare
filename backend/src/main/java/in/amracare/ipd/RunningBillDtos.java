package in.amracare.ipd;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** DEV-057 the in-patient running bill, deposits and the family's link (handbook 9aq). Money is rupees with two decimals. */
public final class RunningBillDtos {
    private RunningBillDtos() {}

    @Schema(name = "IpdDeposit")
    public record Deposit(@NotNull UUID paymentId, @NotNull String receipt, @NotNull String method, @NotNull String amount, @NotNull Instant paidAt, @NotNull String takenBy) {}

    @Schema(name = "RunningBill", description = "What the stay has cost so far and the deposit money held; the family's page shows the same figures")
    public record RunningBill(@NotNull UUID admissionId, @NotNull String admissionNumber, @NotNull UUID patientId, @NotNull String patientName,
                              String wardName, String bedCode, @NotNull Instant admittedAt, int bedDays, @NotNull String bedCharges,
                              @NotNull String consumables,
                              @Schema(description = "The bill so far: every charge, or with a package its price and what lies outside it (DEV-058)") @NotNull String total,
                              @Schema(description = "Deposit money held: paid advances not yet spent on a bill") @NotNull String held,
                              @Schema(description = "held less total; negative when more is owed than held") @NotNull String left,
                              @Schema(description = "What to pay now to clear the charges so far (0 when the deposit covers them)") @NotNull String toPay,
                              @Schema(description = "A deposit was taken and the money left is below the branch's level") boolean low,
                              @Schema(description = "No deposit has been taken for this stay yet") boolean noDeposit, @NotNull String lowLevel, @NotNull List<Deposit> deposits, @NotNull Instant asOf,
                              @Schema(description = "DEV-058: the stay's package, if it has one") PackageDtos.Stay stayPackage,
                              @Schema(description = "DEV-071: the payer's part, when the stay has a pre-authorisation") Cover cover) {}

    @Schema(name = "RunningBillCover", description = "DEV-071 (EC-46): what the payer covers of the bill so far, and the patient's share")
    public record Cover(@NotNull String payerName, @NotNull in.amracare.claims.ClaimDtos.PreauthStatus status,
                        @Schema(description = "The amount last asked for") String requested,
                        @Schema(description = "The amount approved now (0 until the first approval)") @NotNull String approved,
                        @Schema(description = "What the payer covers of the bill so far: the approved amount at most") @NotNull String covered,
                        @Schema(description = "The bill so far less what the payer covers; deposits are measured against this") @NotNull String patientShare,
                        @Schema(description = "The bill so far is 90% of the approval or more: ask for an enhancement soon") boolean nearLimit,
                        @Schema(description = "The bill so far is above the approval: ask for an enhancement") boolean overLimit) {}

    @Schema(name = "LowDeposit")
    public record LowDeposit(@NotNull UUID admissionId, @NotNull String admissionNumber, @NotNull String patientName, String bedCode,
                             @NotNull String left, @NotNull String lowLevel, @NotNull Instant since) {}

    @Schema(name = "NewFamilyLink")
    public record NewFamilyLink(@NotBlank String phone, @NotNull @Pattern(regexp = "en|mr|hi") String language) {}

    @Schema(name = "FamilyLink")
    public record FamilyLink(@NotNull UUID id, @NotNull String phone, @NotNull String language, @NotNull Instant createdAt, @NotNull String createdBy,
                             @NotNull Instant expiresAt, Instant lastSeenAt, boolean active) {}
}
