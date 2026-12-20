package in.amracare.sync;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** DEV-043 offline sync (handbook 9aa). Money is rupees as text with two decimals. */
public final class SyncDtos {
    private SyncDtos() {}

    static final String RUPEES = "[0-9]{1,8}(\\.[0-9]{1,2})?";

    @Schema(name = "SyncCommandType")
    public enum Type {
        @Schema(description = "patient.register") PATIENT_REGISTER,
        @Schema(description = "patient.update") PATIENT_UPDATE,
        @Schema(description = "queue.checkin") QUEUE_CHECKIN,
        @Schema(description = "bill.cash") BILL_CASH;
        String wire() { return name().toLowerCase().replaceFirst("_", "."); }
    }

    @Schema(name = "SyncStatus", description = "APPLIED, REJECTED (kept, shown to staff, the device goes on), WAITING (send the earlier ones first), STOPPED (not done; try again)")
    public enum Status { APPLIED, REJECTED, WAITING, STOPPED }

    public record OfflinePatient(@NotNull UUID patientId, @NotBlank @Size(max = 120) String fullName, @NotBlank @Pattern(regexp = "MALE|FEMALE|OTHER") String sex,
                                 LocalDate dateOfBirth, @Min(0) @Max(120) Integer ageYears, @Size(max = 20) String phone, @Size(max = 80) String locality,
                                 @Pattern(regexp = "en|mr|hi") String preferredLanguage) {}

    @Schema(description = "One field as the device saw it (from) and changed it to (to)")
    public record Change(@Size(max = 200) String from, @Size(max = 200) String to) {}

    public record PatientChange(@NotNull UUID patientId,
                                @Schema(description = "fullName, sex, phone, locality, preferredLanguage") @NotEmpty Map<@Pattern(regexp = "fullName|sex|phone|locality|preferredLanguage") String, @Valid Change> changes) {}

    public record Checkin(@NotBlank @Size(max = 120) String sessionKey, @NotNull UUID patientId, Boolean emergency, @Size(max = 300) String note) {}

    public record OfflineLine(@NotNull UUID chargeItemId, @NotBlank @Size(max = 200) String description, @Size(max = 20) String sacCode,
                              @Min(1) @Max(1000) int qty, @NotBlank @Pattern(regexp = RUPEES) String unitPrice, @Pattern(regexp = RUPEES) String discount,
                              @NotBlank @Pattern(regexp = "0|5|12|18|28|40") String taxRate) {}

    public record OfflineBill(@NotNull UUID billId, @NotNull UUID patientId, @NotEmpty @Size(max = 50) List<@Valid OfflineLine> lines,
                              @NotBlank @Size(max = 16) String billNumber,
                              @Schema(description = "Cash taken with it, if any") @Pattern(regexp = RUPEES) String cash,
                              @Size(max = 16) String receiptNumber) {}

    @Schema(description = "One piece of work done offline. Exactly the part for its type is filled in.")
    public record Command(@NotNull UUID commandId, @Min(1) long seq, @NotNull Type type, @NotNull Instant doneAt,
                          @NotBlank @Size(max = 120) String doneByName,
                          @Valid OfflinePatient patient, @Valid PatientChange change, @Valid Checkin checkin, @Valid OfflineBill bill) {}

    public record SyncRequest(@NotNull @Size(max = 200) List<@Valid Command> commands) {}

    public record Result(@NotNull UUID commandId, long seq, @NotNull Status status, String errorCode, String error,
                         String patientNumber, Integer tokenNumber, String billNumber, String receiptNumber,
                         @Schema(description = "patient.update: fields left for a supervisor (EC-57)") Integer conflicts) {}

    public record SyncResponse(@NotNull List<Result> results, @Schema(description = "The last command of this device dealt with") long lastSeq) {}

    @Schema(description = "Where this device's offline numbering stands, to start or check its counters")
    public record SyncState(@NotNull UUID deviceId, @NotNull String seriesCode, long lastSeq, @NotNull String financialYear,
                            long lastBill, long lastReceipt) {}

    @Schema(name = "SyncConflictKind")
    public enum ConflictKind { FIELD, DUPLICATE }

    public record Conflict(@NotNull UUID id, @NotNull UUID patientId, @NotNull String patientName, @NotNull String patientNumber,
                           @NotNull ConflictKind kind, String field, String serverValue, String deviceValue, String detail,
                           @NotNull String deviceName, @NotNull String doneByName, @NotNull Instant doneAt, @NotNull String status) {}

    public record Resolve(@NotNull @Pattern(regexp = "KEEP|USE_DEVICE|NOTED") String choice) {}
}
