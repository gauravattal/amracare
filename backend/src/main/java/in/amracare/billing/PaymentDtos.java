package in.amracare.billing;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.*;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** DEV-041 payments and refunds (handbook 9x). Money is rupees as text with two decimals. */
public final class PaymentDtos {
    private PaymentDtos() {}

    static final String RUPEES = "[0-9]{1,8}(\\.[0-9]{1,2})?";

    @Schema(name = "PaymentMethod")
    public enum Method { CASH, CARD, UPI, CREDIT_NOTE }

    @Schema(name = "PaymentStatus")
    public enum Status { PENDING, PAID, FAILED }

    public record Payment(@NotNull UUID id, @Schema(description = "The receipt number, once paid") String number, @NotNull Method method,
                          @NotNull String amount, @NotNull Status status, String cardReference, String creditNoteNumber, String gatewayOrderId,
                          @Schema(description = "UPI only: fake (the pretend gateway) or cashfree") String gateway,
                          @NotNull Instant createdAt, @NotNull String createdName, Instant paidAt, String failureReason,
                          @Schema(description = "The bill it was taken at; none for an advance") String billNumber,
                          @Schema(description = "Paid only: on a bill's account, what of it is on that bill; otherwise what is on bills and refunds") String allocated,
                          @Schema(description = "Paid only: what of it is still in the patient's balance") String unallocated) {}

    public record Refund(@NotNull UUID id, @NotNull String number, @NotNull String amount, @NotNull String reason, String creditNoteNumber,
                         @NotNull Instant createdAt, @NotNull String createdName,
                         @Schema(description = "CASH or BANK_TRANSFER") String method, String bankReference, String billNumber) {}

    public record Account(@NotNull UUID billId, String billNumber, @NotNull String billStatus, @NotNull String payable,
                          @Schema(description = "Allocated to this bill (DEV-042)") @NotNull String paid,
                          @Schema(description = "Still to collect (final bills)") @NotNull String due,
                          @Schema(description = "The patient's balance at the branch: money paid and not on a bill, to use on bills or give back") @NotNull String toRefund,
                          @Schema(description = "EC-37: a UPI payment waiting; collect nothing else until it ends") Payment pendingUpi,
                          @NotNull List<Payment> payments, @NotNull List<Refund> refunds,
                          @Schema(description = "Approved credit notes (DEV-042)") String credited,
                          @Schema(description = "Payable less approved credit notes") String net,
                          List<AccountDtos.BillCreditNote> creditNotes) {}

    public record CashOrCard(@NotBlank @Pattern(regexp = RUPEES) String amount,
                             @Schema(description = "The card machine's approval or reference number (card only)") @Size(max = 40) String cardReference) {}

    public record UpiStart(@NotBlank @Pattern(regexp = RUPEES) String amount) {}

    public record UpiPayment(@NotNull Payment payment, @Schema(description = "A QR image (data: URL) when the gateway gives one") String qrImage,
                             @Schema(description = "A upi:// link to open on a phone, when the gateway gives one") String upiLink) {}

    public record UseCreditNote(@NotNull UUID creditNoteId) {}

    public record RefundInput(@NotBlank @Pattern(regexp = RUPEES) String amount, @NotBlank @Size(max = 300) String reason) {}

    public record CreditNoteBalance(@NotNull UUID id, @NotNull String number, @NotNull String credit, @NotNull String remaining, @NotNull Instant returnedAt) {}

    public record CancelUpi(@NotBlank @Size(max = 200) String reason) {}
}
