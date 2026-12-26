package in.amracare.claims;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.*;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** DEV-060 payers and pre-authorisation (handbook 9at). Money is rupees with two decimals; approvals are whole rupees. */
public final class ClaimDtos {
    private ClaimDtos() {}

    public enum PayerKind { INSURER, TPA, SCHEME, CORPORATE }

    public enum DecisionStatus { APPROVED, REJECTED }

    @Schema(name = "Payer")
    public record Payer(@NotNull UUID id, @NotNull String name, @NotNull PayerKind kind, boolean active) {}

    @Schema(name = "NewPayer")
    public record NewPayer(@NotBlank @Size(min = 2, max = 120) String name, @NotNull PayerKind kind) {}

    @Schema(name = "PayerActive")
    public record PayerActive(boolean active) {}

    @Schema(name = "NewPreauth", description = "Start the stay's pre-authorisation: from the patient's coverage (DEV-070), or with a payer and policy number")
    public record NewPreauth(UUID payerId, @Size(max = 40) String policyNumber,
                             @Schema(description = "DEV-070: the patient's coverage to use; then payer and policy come from it") UUID coverageId) {}

    @Schema(name = "NewPreauthDecision", description = "The payer's answer; an enhancement is a later approval with the new total")
    public record NewDecision(@NotNull DecisionStatus status, @NotBlank @Pattern(regexp = "\\d{1,8}") String approvedRupees,
                              @NotBlank @Size(max = 60) String reference, @Size(max = 300) String note) {}

    @Schema(name = "PreauthDecision")
    public record Decision(@NotNull UUID id, @NotNull Integer seq, @NotNull DecisionStatus status, @NotNull String approved, @NotNull String reference,
                           String note, @NotNull Instant recordedAt, @NotNull String recordedBy) {}

    @Schema(name = "Preauth", description = "The stay's pre-authorisation and the payer's answers, latest last")
    public record Preauth(@NotNull UUID id, @NotNull UUID admissionId, @NotNull Payer payer, @NotNull String policyNumber,
                          @Schema(description = "The amount that counts now: the latest decision's, 0 if none or rejected") @NotNull String approved,
                          @NotNull List<Decision> decisions, @NotNull Instant createdAt, @NotNull String createdBy) {}

    /** What the final bill needs: the latest approval, if the latest decision is one. */
    public record Approval(UUID decisionId, UUID payerId, String payerName, long approvedPaise) {}

    // ---------------------------------------------------------------- DEV-070 plans and coverage (handbook 9av)

    @Schema(name = "PayerPlan")
    public record Plan(@NotNull UUID id, @NotNull UUID payerId, @NotNull String name,
                       @Schema(description = "Room rent the plan pays per day, rupees") String roomRentLimit,
                       @Schema(description = "Share of each bill the patient pays, percent") Integer copayPercent, boolean active) {}

    @Schema(name = "NewPayerPlan")
    public record NewPlan(@NotBlank @Size(min = 2, max = 120) String name, @Pattern(regexp = "\\d{1,7}") String roomRentLimitRupees,
                          @Min(0) @Max(100) Integer copayPercent) {}

    @Schema(name = "PayerPlanChange")
    public record PlanChange(boolean active, @Pattern(regexp = "\\d{1,7}") String roomRentLimitRupees, @Min(0) @Max(100) Integer copayPercent) {}

    public enum Relation { SELF, SPOUSE, CHILD, PARENT, OTHER }

    public enum CoverageState { CURRENT, NOT_YET, EXPIRED, ENDED }

    @Schema(name = "NewCoverage", description = "A patient's insurance, scheme or company cover")
    public record NewCoverage(@NotNull UUID payerId, UUID planId, @NotBlank @Size(max = 40) String memberNumber, @NotNull Relation relation,
                              @Size(max = 120) String holderName, java.time.LocalDate validFrom, java.time.LocalDate validTo,
                              @Pattern(regexp = "\\d{1,9}") String sumInsuredRupees) {}

    @Schema(name = "EndCoverage")
    public record EndCoverage(@NotBlank @Size(min = 3, max = 200) String reason) {}

    @Schema(name = "Coverage")
    public record Coverage(@NotNull UUID id, @NotNull UUID patientId, @NotNull UUID payerId, @NotNull String payerName, @NotNull PayerKind payerKind,
                           UUID planId, String planName, String roomRentLimit, Integer copayPercent,
                           @NotNull String memberNumber, @NotNull Relation relation, String holderName,
                           java.time.LocalDate validFrom, java.time.LocalDate validTo, String sumInsured,
                           @Schema(description = "Against today in India: usable now, not yet, expired, or ended") @NotNull CoverageState state,
                           @NotNull Instant createdAt, @NotNull String createdBy, Instant endedAt, String endedBy, String endedReason) {}
}
