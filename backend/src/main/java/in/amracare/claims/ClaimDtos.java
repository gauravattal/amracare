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

    @Schema(name = "NewPreauth", description = "Start the stay's pre-authorisation with a payer")
    public record NewPreauth(@NotNull UUID payerId, @NotBlank @Size(max = 40) String policyNumber) {}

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
}
