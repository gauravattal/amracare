package in.amracare.billing;

import in.amracare.billing.PaymentDtos.Payment;
import in.amracare.billing.PaymentDtos.Refund;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.*;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** DEV-042 patient accounts, advances, bill credit notes and refund requests (handbook 9y). Money is rupees as text. */
public final class AccountDtos {
    private AccountDtos() {}

    static final String RUPEES = PaymentDtos.RUPEES;

    @Schema(name = "BillCreditNoteKind")
    public enum Kind { DISCOUNT, CANCEL }

    @Schema(name = "ApprovalStatus", description = "REQUESTED waits for someone else; PAID only for refund requests")
    public enum Approval { REQUESTED, APPROVED, REJECTED, PAID }

    @Schema(description = "A credit note on a final bill. The bill itself never changes; its net is payable less approved credit notes.")
    public record BillCreditNote(@NotNull UUID id, @NotNull UUID billId, @NotNull String billNumber, @NotNull Kind kind,
                                 @Schema(description = "Given when approved") String number, @NotNull String amount, @NotNull String reason,
                                 @NotNull Approval status, @NotNull Instant requestedAt, @NotNull String requestedName,
                                 Instant decidedAt, String decidedName, String decisionNote,
                                 @Schema(description = "Whether the signed-in user may approve or reject it (someone else asked)") boolean canDecide) {}

    public record CreditNoteRequest(@NotBlank @Pattern(regexp = RUPEES) String amount, @NotBlank @Size(max = 300) String reason) {}

    public record Decision(@Size(max = 300) String note) {}

    public record OpenBill(@NotNull UUID billId, @NotNull String number, @NotNull Instant finalisedAt, @NotNull String net,
                           @NotNull String paid, @NotNull String due) {}

    @Schema(description = "A bank-transfer refund: asked for, approved by someone else, then marked paid with the bank's reference")
    public record RefundRequest(@NotNull UUID id, @NotNull UUID patientId, @NotNull String patientName, String billNumber, @NotNull String amount,
                                @NotNull String reason, @NotNull String accountName, @NotNull String accountNumber, @NotNull String ifsc,
                                @NotNull Approval status, @NotNull Instant requestedAt, @NotNull String requestedName,
                                Instant decidedAt, String decidedName, String decisionNote, String refundNumber, String bankReference,
                                boolean canDecide) {}

    public record RefundRequestInput(@NotBlank @Pattern(regexp = RUPEES) String amount, @NotBlank @Size(max = 300) String reason,
                                     @NotBlank @Size(max = 100) String accountName,
                                     @NotBlank @Pattern(regexp = "[0-9]{9,18}") String accountNumber,
                                     @NotBlank @Pattern(regexp = "[A-Z]{4}0[A-Z0-9]{6}") String ifsc,
                                     @Schema(description = "The bill it is about, if any") UUID billId) {}

    public record Transferred(@NotBlank @Pattern(regexp = "[A-Za-z0-9/-]{4,40}") String bankReference) {}

    public record CashRefund(@NotBlank @Pattern(regexp = RUPEES) String amount, @NotBlank @Size(max = 300) String reason,
                             @Schema(description = "The bill it is about, if any") UUID billId) {}

    @Schema(description = "Optional amount; without it, as much as the balance and the bill allow")
    public record UseBalance(@Pattern(regexp = RUPEES) String amount) {}

    public record PatientAccount(@NotNull UUID patientId, @NotNull String patientName,
                                 @Schema(description = "Paid and not yet used: an advance the patient can spend on bills or get back") @NotNull String balance,
                                 @Schema(description = "Refunds above this go by bank transfer with approval") @NotNull String cashRefundLimit,
                                 @NotNull List<OpenBill> openBills, @NotNull String due,
                                 @Schema(description = "EC-37: a UPI advance waiting; take no other advance until it ends") Payment pendingUpi,
                                 @NotNull List<Payment> payments, @NotNull List<Refund> refunds, @NotNull List<RefundRequest> refundRequests) {}

    public record Settled(@NotNull String used, @NotNull List<OpenBill> bills) {}

    public record BillingSettings(@NotBlank @Pattern(regexp = RUPEES) String cashRefundLimit) {}
}
