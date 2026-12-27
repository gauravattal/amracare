package in.amracare.clinical;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.*;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** DEV-033 lab tests, orders and results (handbook 9p). */
public final class LabDtos {
    private LabDtos() {}

    @Schema(name = "LabCategory")
    public enum Category { BLOOD, URINE, STOOL, IMAGING, CARDIAC, OTHER }

    @Schema(name = "LabUrgency")
    public enum Urgency { ROUTINE, URGENT }

    @Schema(name = "LabItemStatus")
    public enum ItemStatus { ORDERED, RESULTED, CANCELLED }

    public record LabTest(@NotNull UUID id, @NotNull String code, @NotNull String name, @NotNull Category category, String sample,
                          @NotNull Boolean active, @NotNull Integer version) {}

    public record LabTestInput(
        @Schema(description = "Short code, capitals, digits and dashes, e.g. CBC") @NotBlank @Pattern(regexp = "[A-Za-z0-9][A-Za-z0-9-]{0,19}") String code,
        @NotBlank @Size(max = 120) String name, @NotNull Category category, @Size(max = 60) String sample,
        @Schema(description = "When changing: false switches the test off (never deleted)") Boolean active,
        @Schema(description = "When changing: the version the screen showed") Integer version) {}

    public record LabStarterResult(@NotNull Integer added, @NotNull Integer alreadyThere) {}

    public record NewLabOrder(@NotNull @Size(min = 1, max = 20) List<@NotNull UUID> testIds, Urgency urgency, @Size(max = 300) String note) {}

    public record CancelLabItem(@NotBlank @Size(max = 300) String reason) {}

    public record ReviewLabResult(@Size(max = 300) String comment) {}

    public record LabResult(@NotNull UUID id, @NotNull String contentType, @NotNull String fileName, @NotNull Long size, String summary,
                            @NotNull Boolean abnormal, LocalDate reportedOn, @NotNull Instant uploadedAt, @NotNull String uploadedByName,
                            UUID supersedes, String correctionReason,
                            Instant reviewedAt, String reviewedByName, String reviewComment) {}

    public record LabItem(@NotNull UUID id, @NotNull UUID testId, @NotNull String testName, @NotNull Category category, @NotNull ItemStatus status,
                          Instant cancelledAt, String cancelReason,
                          @Schema(description = "The result in force (newest upload)") LabResult result,
                          @Schema(description = "Earlier uploads replaced by corrections, newest first") @NotNull List<LabResult> earlier) {}

    public record LabOrder(@NotNull UUID id, @NotNull UUID encounterId, @NotNull UUID patientId, @NotNull Urgency urgency, String note,
                           @NotNull Instant orderedAt, @NotNull String orderedByName, @NotNull List<LabItem> items) {}

    /** A test waiting for its result, for the lab desk; or a result waiting for the doctor's review. */
    public record LabWork(@NotNull UUID itemId, @NotNull UUID orderId, @NotNull UUID encounterId, @NotNull UUID patientId,
                          @NotNull String patientName, @NotNull String patientNumber, @NotNull String testName, @NotNull Category category,
                          @NotNull Urgency urgency, String note, @NotNull Instant orderedAt, @NotNull String orderedByName,
                          UUID resultId, Boolean abnormal, String summary, Instant uploadedAt,
                          @Schema(description = "DEV-096: the sample id to write on the tube and enter at the analyser") @NotNull String sampleId) {}
}
