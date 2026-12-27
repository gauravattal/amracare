package in.amracare.tally;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** DEV-082 Tally export (handbook 9bf). Money as rupee strings. */
public final class TallyDtos {
    private TallyDtos() {}
    static final String NAME = "^[^<>\"&\\p{Cntrl}]{1,80}$";

    @Schema(name = "TallyLedgers", description = "The ledger names in the hospital's Tally company. GST ledgers get the rate added (\"Output CGST 6%\"), so does Purchases")
    public record Ledgers(
        @NotNull @Pattern(regexp = NAME) String patients, @NotNull @Pattern(regexp = NAME) String cash, @NotNull @Pattern(regexp = NAME) String card,
        @NotNull @Pattern(regexp = NAME) String upi, @NotNull @Pattern(regexp = NAME) String bank, @NotNull @Pattern(regexp = NAME) String tdsReceivable,
        @NotNull @Pattern(regexp = NAME) String roundOff, @NotNull @Pattern(regexp = NAME) String consultation, @NotNull @Pattern(regexp = NAME) String procedure,
        @NotNull @Pattern(regexp = NAME) String lab, @NotNull @Pattern(regexp = NAME) String room, @NotNull @Pattern(regexp = NAME) String other,
        @NotNull @Pattern(regexp = NAME) String pharmacy, @NotNull @Pattern(regexp = NAME) String inpatient, @NotNull @Pattern(regexp = NAME) String discounts,
        @NotNull @Pattern(regexp = NAME) String pharmacyReturns, @NotNull @Pattern(regexp = NAME) String purchases,
        @NotNull @Pattern(regexp = NAME) String outputCgst, @NotNull @Pattern(regexp = NAME) String outputSgst,
        @NotNull @Pattern(regexp = NAME) String inputCgst, @NotNull @Pattern(regexp = NAME) String inputSgst, @NotNull @Pattern(regexp = NAME) String inputIgst) {
        static final Ledgers DEFAULT = new Ledgers("Patients", "Cash", "Card collections", "UPI collections", "Bank", "TDS receivable", "Round off",
            "Consultation fees", "Procedure charges", "Laboratory charges", "Room charges", "Other hospital charges", "Pharmacy sales", "In-patient charges",
            "Bill discounts and cancellations", "Pharmacy returns", "Purchases", "Output CGST", "Output SGST", "Input CGST", "Input SGST", "Input IGST");
    }

    @Schema(name = "TallySetting")
    public record Setting(@Size(max = 120) String company, @NotNull @Valid Ledgers ledgers, @NotNull Integer version) {}

    @Schema(name = "TallyCount", description = "Vouchers of one type in the period")
    public record Count(@NotNull String type, @NotNull Integer vouchers, @NotNull String amount) {}

    @Schema(name = "TallyPreview", description = "What an export of the period would hold; problems stop it")
    public record Preview(@NotNull LocalDate from, @NotNull LocalDate to, @NotNull List<Count> counts, @NotNull Integer ledgers, @NotNull List<String> problems,
                          @NotNull List<Export> earlier) {}

    @Schema(name = "NewTallyExport")
    public record NewExport(@NotNull LocalDate from, @NotNull LocalDate to, Boolean again) {}

    @Schema(name = "TallyExport", description = "An exported period; its two files can be downloaded again and hold the same vouchers")
    public record Export(@NotNull UUID id, @NotNull LocalDate from, @NotNull LocalDate to, @NotNull Integer vouchers, @NotNull Integer ledgers,
                         @NotNull String sales, @NotNull String receipts, @NotNull String purchases, @NotNull String createdName, @NotNull Instant createdAt) {}
}
