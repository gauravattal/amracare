package in.amracare.telecon;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.UUID;

/** DEV-095 teleconsultations (handbook 9bk). */
public final class TeleDtos {
    private TeleDtos() {}

    @Schema(name = "TeleMode") public enum Mode { VIDEO, AUDIO, TEXT }
    @Schema(name = "TeleInitiator", description = "Who started the consultation; when not the patient, consent must be explicit and recorded")
    public enum Initiator { PATIENT, DOCTOR, CAREGIVER, HEALTH_WORKER }
    @Schema(name = "TeleIdentity", description = "How the patient was identified: known to the doctor, by name, age and address, by a photo ID, or a caregiver vouches")
    public enum Identity { KNOWN_PATIENT, NAME_AGE_ADDRESS, PHOTO_ID, CAREGIVER_VOUCHES }
    @Schema(name = "TeleConsent") public enum Consent { IMPLIED, EXPLICIT }
    @Schema(name = "TeleOutcome", description = "ADVICE_GIVEN; SEE_IN_PERSON (cannot be handled remotely); EMERGENCY_REFERRED; CALL_FAILED")
    public enum Outcome { ADVICE_GIVEN, SEE_IN_PERSON, EMERGENCY_REFERRED, CALL_FAILED }

    @Schema(name = "NewTeleconsult")
    public record Start(@NotNull UUID patientId, @NotNull Mode mode, @NotNull Initiator initiatedBy, @NotNull Boolean firstConsult, @NotNull Identity identity,
                        @Size(max = 200) String identityNote, @NotNull Boolean consentGiven, @Size(max = 200) String consentNote, @Size(max = 120) String caregiverName) {}

    @Schema(name = "TeleconsultEnd")
    public record End(@Size(max = 2000) String complaint, @Size(max = 2000) String findings, @NotNull @Size(min = 2, max = 4000) String advice,
                      @NotNull Outcome outcome, @Size(max = 200) String followUp) {}

    @Schema(name = "Teleconsult", description = "A teleconsultation: who, how identified, consent, mode, and the record of the call once ended")
    public record Teleconsult(@NotNull UUID id, @NotNull UUID patientId, @NotNull String patientName, String patientNumber, @NotNull String doctorName,
                              @NotNull String doctorRegistration, @NotNull Mode mode, @NotNull Initiator initiatedBy, @NotNull Boolean firstConsult,
                              @NotNull Identity identity, String identityNote, @NotNull Consent consent, String consentNote, String caregiverName,
                              @NotNull Instant startedAt, Instant endedAt, Integer minutes, String complaint, String findings, String advice, Outcome outcome,
                              String followUp) {}
}
