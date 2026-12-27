package in.amracare.claims;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** DEV-073 the claim tracker (handbook 9ax). Money is rupees with two decimals. */
public final class ClaimTrackerDtos {
    private ClaimTrackerDtos() {}

    public enum ClaimStatus { TO_SUBMIT, SUBMITTED, QUERY, PARTLY_SETTLED, REJECTED, CLOSED }

    public enum EventKind { SUBMITTED, QUERY, QUERY_ANSWERED, ENHANCED, SETTLED, REJECTED, APPEALED, TO_PATIENT, WRITE_OFF_ASKED, WRITE_OFF_APPROVED, WRITE_OFF_REFUSED }

    public enum RejectionReason { NOT_COVERED, WAITING_PERIOD, PRE_EXISTING, POLICY_LAPSED, DOCUMENTS_INCOMPLETE, NON_DISCLOSURE, LATE_INTIMATION, OTHER }

    public enum DeductionReason { TDS, NON_PAYABLE_ITEMS, ROOM_RENT_LIMIT, COPAY, PROPORTIONATE, TARIFF_DIFFERENCE, OTHER }

    static final String AMOUNT = "\\d{1,10}(\\.\\d{1,2})?";

    @Schema(name = "ClaimToFile", description = "A final bill with a payer's share and no claim yet")
    public record ToFile(@NotNull UUID billId, @NotNull String billNumber, @NotNull UUID admissionId, @NotNull String patientName, @NotNull String payerName,
                         @NotNull String payerShare, @NotNull Instant finalisedAt) {}

    @Schema(name = "NewClaim")
    public record NewClaim(@NotNull UUID billId) {}

    @Schema(name = "ClaimSummary")
    public record Summary(@NotNull UUID id, @NotNull String billNumber, @NotNull String patientName, @NotNull String payerName, String claimNumber,
                          @NotNull ClaimStatus status, @NotNull String claimed, @NotNull String settled, @NotNull String outstanding,
                          @Schema(description = "The open query's deadline, if one is open") LocalDate queryDueOn, @NotNull Instant createdAt) {}

    @Schema(name = "ClaimDeduction")
    public record Deduction(@NotNull DeductionReason reason, @NotNull String amount, String note) {}

    @Schema(name = "ClaimEvent")
    public record Event(@NotNull UUID id, @NotNull Integer seq, @NotNull EventKind kind, String amount, String claimNumber, LocalDate dueOn,
                        RejectionReason reason, String text, String reference, @NotNull LocalDate occurredOn, UUID answers,
                        @NotNull List<Deduction> deductions, @NotNull Instant recordedAt, @NotNull String recordedBy,
                        @Schema(description = "QUERY: answered; WRITE_OFF_ASKED: decided") boolean closed) {}

    @Schema(name = "ClaimDocument")
    public record Document(@NotNull UUID id, @NotNull String name, @NotNull String contentType, @NotNull String fileName, @NotNull Long size,
                           @NotNull Instant uploadedAt, @NotNull String uploadedBy) {}

    @Schema(name = "Claim", description = "A claim and everything recorded on it, oldest first")
    public record Claim(@NotNull UUID id, @NotNull UUID billId, @NotNull String billNumber, @NotNull UUID admissionId, @NotNull String admissionNumber,
                        @NotNull UUID patientId, @NotNull String patientName, @NotNull UUID payerId, @NotNull String payerName, String claimNumber,
                        @NotNull ClaimStatus status,
                        @Schema(description = "What is claimed now: the payer's share, or an enhancement's new total") @NotNull String claimed,
                        @Schema(description = "What the payer paid") @NotNull String settled,
                        @Schema(description = "Tax the payer kept (TDS); a credit for the hospital, not a loss") @NotNull String tds,
                        @Schema(description = "What the payer held back, other than TDS") @NotNull String deducted,
                        @NotNull String movedToPatient, @NotNull String writtenOff,
                        @Schema(description = "Claimed less paid, TDS, moved to the patient and written off") @NotNull String outstanding,
                        @Schema(description = "A write-off waits for approval") boolean writeOffWaiting,
                        @NotNull List<Event> events, @NotNull List<Document> documents, @NotNull Instant createdAt, @NotNull String createdBy) {}

    @Schema(name = "ClaimSubmit")
    public record Submit(@NotBlank @Size(max = 60) String claimNumber, @NotNull LocalDate submittedOn, @Size(max = 1000) String note) {}

    @Schema(name = "ClaimQuery", description = "EC-47: the payer's query and the date it must be answered by")
    public record Query(@NotBlank @Size(max = 1000) String question, @NotNull LocalDate receivedOn, @NotNull LocalDate dueOn) {}

    @Schema(name = "ClaimQueryAnswer")
    public record Answer(@NotBlank @Size(max = 1000) String answer, @NotNull LocalDate sentOn) {}

    @Schema(name = "ClaimEnhance", description = "Ask the payer for a new, larger total")
    public record Enhance(@NotBlank @Pattern(regexp = AMOUNT) String newTotal, @NotNull LocalDate sentOn, @Size(max = 1000) String note) {}

    @Schema(name = "ClaimDeductionLine")
    public record DeductionLine(@NotNull DeductionReason reason, @NotBlank @Pattern(regexp = AMOUNT) String amount, @Size(max = 200) String note) {}

    @Schema(name = "ClaimSettle", description = "EC-48: money from the payer, with what it held back line by line")
    public record Settle(@NotBlank @Pattern(regexp = AMOUNT) String paid, @NotNull LocalDate paidOn, @Size(max = 60) String utr,
                         @NotNull @Size(max = 20) List<@Valid DeductionLine> deductions, @Size(max = 1000) String note) {}

    @Schema(name = "ClaimReject", description = "EC-49: the payer rejected the claim, with its reason")
    public record Reject(@NotNull RejectionReason reason, @NotBlank @Size(max = 1000) String text, @NotNull LocalDate rejectedOn, @Size(max = 60) String reference) {}

    @Schema(name = "ClaimAppeal")
    public record Appeal(@NotBlank @Size(max = 1000) String note, @NotNull LocalDate sentOn) {}

    @Schema(name = "ClaimShortfall", description = "Move part of what is outstanding to the patient, or ask to write it off")
    public record Shortfall(@NotBlank @Pattern(regexp = AMOUNT) String amount, @NotBlank @Size(min = 3, max = 1000) String note) {}

    @Schema(name = "ClaimWriteOffDecision")
    public record WriteOffDecision(boolean approve, @Size(max = 1000) String note) {}

    @Schema(name = "ClaimQueryDue", description = "EC-47: an open query, soonest deadline first")
    public record QueryDue(@NotNull UUID claimId, @NotNull UUID queryId, @NotNull String patientName, @NotNull String payerName, String claimNumber,
                           @NotNull String question, @NotNull LocalDate dueOn, @NotNull Integer daysLeft) {}

    @Schema(name = "ClaimRejectionRow", description = "EC-49: rejections by payer and reason")
    public record RejectionRow(@NotNull String payerName, @NotNull RejectionReason reason, @NotNull Integer count, @NotNull String amount) {}

    @Schema(name = "ClaimsSetting", description = "Who is reminded before a query's deadline")
    public record Setting(String reminderName, String reminderPhone, @NotNull String reminderLang, @NotNull Integer remindDays, @NotNull Integer version) {}

    @Schema(name = "SaveClaimsSetting")
    public record SaveSetting(@Size(max = 100) String reminderName, @Size(max = 20) String reminderPhone, @NotNull @Pattern(regexp = "en|mr|hi") String reminderLang,
                              @NotNull @Min(1) @Max(15) Integer remindDays, @NotNull Integer version) {}

    // ------------------------------------------------------------ DEV-074 receivables

    @Schema(name = "ClaimAgeBucket", description = "Days since the claim was sent: 0-30, 31-60, 61-90, 91-180, over 180; NOT_SENT for claims not yet sent")
    public enum AgeBucket { NOT_SENT, D0_30, D31_60, D61_90, D91_180, OVER_180 }

    @Schema(name = "ReceivableRow", description = "What one payer still owes on the branch's claims, by age")
    public record ReceivableRow(UUID payerId, @NotNull String payerName, @NotNull Integer claims, @NotNull String notSent, @NotNull String d0to30,
                                @NotNull String d31to60, @NotNull String d61to90, @NotNull String d91to180, @NotNull String over180, @NotNull String total) {}

    @Schema(name = "ReceivableClaim", description = "One claim with money still to come, as of the report's date")
    public record ReceivableClaim(@NotNull UUID claimId, @NotNull String payerName, @NotNull String patientName, @NotNull String billNumber,
                                  String claimNumber, LocalDate sentOn, Integer ageDays, @NotNull AgeBucket bucket, @NotNull ClaimStatus status,
                                  @NotNull String outstanding) {}

    @Schema(name = "Receivables", description = "Claim receivables by payer and age as of a date; computed from the claims' events")
    public record Receivables(@NotNull LocalDate asOf, @NotNull List<ReceivableRow> payers, @NotNull ReceivableRow total,
                              @NotNull List<ReceivableClaim> claims) {}
}
