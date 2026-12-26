package in.amracare.ipd;

import in.amracare.billing.BillingDtos;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.*;

import java.util.UUID;

/** DEV-060 a stay's final bill and its payer and patient split (handbook 9at). Money is rupees with two decimals. */
public final class FinalBillDtos {
    private FinalBillDtos() {}

    @Schema(name = "FinalBillPayer", description = "The payer whose latest answer counts, and the amount it approved")
    public record Payer(@NotNull UUID payerId, @NotNull String name, @NotNull String policyNumber, @NotNull String approved, @NotNull String reference) {}

    @Schema(name = "StayFinalBill", description = "The stay's final bill (none until it is made) and how it splits between payer and patient")
    public record FinalBill(@NotNull UUID admissionId, @NotNull String admissionNumber, @NotNull String patientName, boolean discharged,
                            @Schema(description = "The bill: a draft until finalised") BillingDtos.Bill bill,
                            @Schema(description = "The payer's approval, when the latest answer is one") Payer payer,
                            @Schema(description = "A pre-authorisation is waiting for the payer's answer: the bill cannot be finalised") boolean preauthWaiting,
                            @Schema(description = "The pre-authorisation was rejected: the patient pays it all") boolean preauthRejected,
                            @NotNull String total, @NotNull String payerShare, @NotNull String patientShare,
                            @Schema(description = "The patient's deposits not yet spent") @NotNull String depositHeld,
                            @Schema(description = "What the patient still owes after deposits") @NotNull String patientDue,
                            @Schema(description = "What goes back to the patient from deposits, by refund") @NotNull String depositLeft) {}

    @Schema(name = "FinalBillPatientOnly", description = "Mark a line as the patient's alone (the payer does not pay it), with the version read")
    public record PatientOnly(boolean patientOnly, @NotNull Integer version) {}

    @Schema(name = "FinaliseFinalBill", description = "Finalise with the bill version and the payer's share the screen showed")
    public record Finalise(@NotNull Integer version, @NotBlank @Pattern(regexp = "\\d{1,10}(\\.\\d{1,2})?") String payerShare) {}

    public enum Waiting { NONE, DRAFT }

    @Schema(name = "FinalBillWaiting", description = "A discharged stay whose final bill is not finalised yet")
    public record Pending(@NotNull UUID admissionId, @NotNull String admissionNumber, @NotNull UUID patientId, @NotNull String patientName,
                          @NotNull java.time.Instant dischargedAt, @NotNull Waiting bill) {}
}
