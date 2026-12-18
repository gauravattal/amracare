package in.amracare.clinical;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** DEV-030 encounters and clinical notes (handbook 9m). */
public final class EncounterDtos {
    private EncounterDtos() {}

    public enum NoteStatus { DRAFT, SIGNED }

    /** Where the note stands: nothing written, a draft, signed, or signed and later changed (amended). */
    public enum NoteState { EMPTY, DRAFT, SIGNED, AMENDED }

    public record StartEncounter(@NotNull UUID tokenId) {}

    public record NoteText(
        @Size(max = 4000) String chiefComplaint, @Size(max = 4000) String history, @Size(max = 4000) String examination,
        @Size(max = 4000) String diagnosis, @Size(max = 4000) String plan, @Size(max = 4000) String followUp) {}

    public record SaveNote(
        @NotNull @Valid NoteText text,
        @Schema(description = "Sign now (the note then cannot change; later changes are amendments)") Boolean sign,
        @Schema(description = "Needed when changing a signed note, or more than 24 hours after care (EC-21)") @Size(max = 500) String reason,
        @Schema(description = "The newest version the screen showed (0 for none): someone else's save in between is refused") @NotNull @Min(0) Integer baseVersion) {}

    public record NoteVersion(@NotNull Integer version, @NotNull NoteStatus status, @NotNull NoteText text, @NotNull Instant writtenAt,
                              @NotNull String writtenBy, @NotNull String writtenByName, String reason) {}

    public record Encounter(
        @NotNull UUID id, @NotNull UUID patientId, @NotNull String patientName, @NotNull String patientNumber,
        UUID tokenId, String sessionKey, @NotNull UUID facilityId, @NotNull String doctorName,
        @Schema(description = "EC-21: when care was given") @NotNull Instant careStartedAt, @NotNull String startedBy,
        @NotNull NoteState state,
        @Schema(description = "The newest version (draft or signed)") NoteVersion current,
        @Schema(description = "The newest signed version") NoteVersion signed,
        @Schema(description = "All versions, newest first") @NotNull List<NoteVersion> versions,
        @Schema(description = "Saving now needs a reason (more than 24 hours after care, or the note was signed)") @NotNull Boolean reasonNeeded) {}

    /** A visit in a patient's history or in the unsigned list. */
    public record EncounterSummary(@NotNull UUID id, @NotNull UUID patientId, @NotNull String patientName, @NotNull String patientNumber,
                                   @NotNull String doctorName, @NotNull Instant careStartedAt, @NotNull NoteState state,
                                   String diagnosis, Instant signedAt, String signedByName, @NotNull String startedBy) {}
}
