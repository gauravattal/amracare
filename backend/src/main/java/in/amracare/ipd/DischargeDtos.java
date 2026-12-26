package in.amracare.ipd;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.*;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** DEV-059 the discharge summary and discharge types (handbook 9as, EC-34). */
public final class DischargeDtos {
    private DischargeDtos() {}

    @Schema(name = "DischargeType", description = "NORMAL; DAMA: against medical advice; ABSCONDED: left without discharge; DEATH")
    public enum Type { NORMAL, DAMA, ABSCONDED, DEATH }

    @Schema(name = "MannerOfDeath")
    public enum Manner { NATURAL, ACCIDENT, SUICIDE, HOMICIDE, PENDING }

    @Schema(name = "DischargeDocumentKind")
    public enum Doc { SUMMARY, DAMA_DECLARATION, ABSCONDING_REPORT, DEATH_SUMMARY, CAUSE_OF_DEATH }

    /** The summary's fields; which are needed depends on the type (checked when signing). Each at most 4,000 characters. */
    @Schema(name = "DischargeBody")
    public record Body(@Size(max = 4000) String diagnosis, @Size(max = 4000) String presentingComplaints, @Size(max = 4000) String courseInHospital,
                       @Size(max = 4000) String procedures, @Size(max = 4000) String investigations, @Size(max = 4000) String conditionAtDischarge,
                       @Size(max = 4000) String medicines, @Size(max = 4000) String advice, @Size(max = 4000) String followUp,
                       @Size(max = 4000) String damaReason, @Size(max = 4000) String risksExplained, @Size(max = 120) String takenBy,
                       @Size(max = 60) String takenByRelation, @Size(max = 120) String witness,
                       @Size(max = 200) String lastSeenAt, @Size(max = 120) String noticedBy, @Size(max = 4000) String searchDone, @Size(max = 4000) String informed,
                       @Size(max = 1000) String causeImmediate, @Size(max = 1000) String causeAntecedent, @Size(max = 1000) String causeUnderlying,
                       @Size(max = 1000) String otherConditions, Manner mannerOfDeath, @Size(max = 120) String pronouncedBy,
                       @Size(max = 200) String bodyHandedTo, Boolean mlc) {}

    @Schema(name = "DischargeDraft", description = "Save the summary as written so far (any fields)")
    public record Draft(@NotNull Type type, @NotNull Body body, Instant dischargedAt, @Min(0) int version) {}

    @Schema(name = "DischargeSign", description = "Sign the summary and discharge: version is the latest one read (0 when none)")
    public record Sign(@NotNull Type type, @NotNull Body body, @NotNull Instant dischargedAt, @Min(0) int version) {}

    @Schema(name = "DischargeDocument")
    public record Document(@NotNull Doc kind, @NotNull String title) {}

    @Schema(name = "DischargeSummary")
    public record Summary(@NotNull UUID admissionId, @NotNull String admissionNumber, @NotNull String patientName, @NotNull Instant admittedAt,
                          @Schema(description = "The latest version; 0 when nothing is written yet") int version, Type type, Body body, Instant dischargedAt,
                          boolean signed, String writtenBy, Instant writtenAt, @NotNull List<Document> documents,
                          @Schema(description = "For a death: the patient is recorded deceased") boolean deceased) {}
}
