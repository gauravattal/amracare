package in.amracare.patient;

import in.amracare.patient.PatientTypes.*;
import io.swagger.v3.oas.annotations.media.Schema;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Requests and answers of /api/patients (DEV-022). */
public final class PatientDtos {
    private PatientDtos() {}

    /**
     * A new patient. Normal: fullName, sex, dateOfBirth or ageYears. Unknown emergency patient (EC-04): unknown=true,
     * sex and ageYears (an estimate); no name or phone needed. Newborn (EC-06): newbornOfId = the mother; the name
     * defaults to "Baby of <mother>" and the phone to hers.
     */
    public record NewPatient(
        @Size(max = 120) String fullName,
        @NotNull Sex sex,
        @PastOrPresent LocalDate dateOfBirth,
        @Min(0) @Max(120) Integer ageYears,
        @Size(max = 20) String phone,
        PhoneRelation phoneRelation,
        @Size(max = 80) String locality,
        Language preferredLanguage,
        @Size(max = 20) List<@NotBlank @Size(max = 60) String> allergies,
        Boolean unknown,
        UUID newbornOfId,
        @Schema(description = "true when staff saw the possible duplicates and this is still a new person (EC-02)")
        Boolean confirmedNew,
        @Schema(description = "The patient cannot make decisions (EC-07); needs capacityNote")
        Boolean lacksCapacity,
        @Size(max = 300) String capacityNote,
        @Schema(description = "A guardian to link at once, for a child or a patient who cannot decide (EC-07)")
        @Valid NewLink guardian) {}

    /** The fields a duplicate check looks at, sent while the form is being filled in. */
    public record DuplicateQuery(@Size(max = 120) String fullName, Sex sex, LocalDate dateOfBirth,
                                 @Min(0) @Max(120) Integer ageYears, @Size(max = 20) String phone) {}

    /** A change to an existing record (also how an unknown patient is identified). version must be the one read. */
    public record PatientUpdate(
        @NotBlank @Size(max = 120) String fullName,
        @NotNull Sex sex,
        @PastOrPresent LocalDate dateOfBirth,
        @Min(0) @Max(120) Integer ageYears,
        @Size(max = 20) String phone,
        PhoneRelation phoneRelation,
        @Size(max = 80) String locality,
        @NotNull Language preferredLanguage,
        @Size(max = 20) List<@NotBlank @Size(max = 60) String> allergies,
        @NotNull Integer version,
        @Schema(description = "Left out: unchanged") Boolean lacksCapacity,
        @Size(max = 300) String capacityNote) {}

    public record MergeRequest(@NotNull UUID intoId, @NotBlank @Size(max = 300) String reason) {}

    public record UnmergeRequest(@NotBlank @Size(max = 300) String reason) {}

    /** One line in a search or duplicate list. reasons: why it may be the same person (duplicate check only). */
    public record PatientSummary(
        @NotNull UUID id, @NotNull String number, @NotNull String fullName, Sex sex, Integer ageYears,
        @NotNull Boolean ageEstimated, String phone, String locality, @NotNull Boolean unknown,
        @NotNull Boolean newborn, List<String> reasons,
        @Schema(description = "A child or a patient who cannot decide, with no guardian linked yet (EC-07)")
        Boolean guardianMissing) {}

    public record PatientDetail(
        @NotNull UUID id, @NotNull String number, @NotNull String fullName, Sex sex, LocalDate birthDate,
        @NotNull Boolean birthDateEstimated, Integer ageYears, String phone, PhoneRelation phoneRelation,
        String locality, @NotNull Language preferredLanguage, @NotNull List<String> allergies,
        @NotNull Boolean unknown, UUID newbornOfId, UUID mergedIntoId, @NotNull Instant registeredAt,
        @NotNull Integer version,
        @Schema(description = "Under 18 (by the recorded or estimated birth date)") Boolean minor,
        Boolean lacksCapacity, String capacityNote,
        @Schema(description = "Decisions and consent go through a guardian: a child, or lacksCapacity") Boolean needsGuardian,
        @Schema(description = "needsGuardian and no guardian linked") Boolean guardianMissing,
        @Schema(description = "DEV-024: ABHA number (14 digits), as the patient gave it") String abhaNumber,
        @Schema(description = "DEV-024: ABHA address, e.g. sunita.patil@abdm") String abhaAddress,
        @Schema(description = "DEV-024: NONE, SELF_DECLARED (given by the patient) or VERIFIED (with ABDM, later)") @NotNull String abhaStatus,
        @Schema(description = "DEV-024: DESK, WEB_BOOKING or SELF_QR") @NotNull String registeredVia) {}

    /**
     * A person to link to a patient (DEV-023): another patient record (relatedPatientId) or a name, with a mobile.
     * guardian = may decide and consent for the patient and see the patient's records in the app; only for a patient
     * who needs a guardian. consentMethod + identityChecked record the guardian's consent now; they can also be
     * recorded later.
     */
    public record NewLink(
        UUID relatedPatientId,
        @Size(max = 120) String name,
        @Size(max = 20) String phone,
        @NotNull Relation relation,
        Boolean guardian,
        ConsentMethod consentMethod,
        @Schema(description = "Staff saw an identity document showing the guardian is an adult") Boolean identityChecked,
        @Size(max = 300) String note) {}

    public record ConsentRecord(@NotNull ConsentMethod method, @NotNull Boolean identityChecked) {}

    public record EndLink(@NotBlank @Size(max = 300) String reason) {}

    /**
     * One link as seen from the record it was asked for. reverse = the link was made on the other record (this record
     * is the related person); relation is then turned round (a child's MOTHER link shows as CHILD on the mother).
     * appAccess = the guardian's phone can open this patient's records in the app now.
     */
    public record PatientLink(
        @NotNull UUID id, @NotNull UUID patientId, UUID relatedPatientId, String relatedNumber, @NotNull String name,
        String phone, @NotNull Relation relation, @NotNull Boolean reverse, @NotNull Boolean guardian,
        ConsentMethod consentMethod, @NotNull Boolean identityChecked, Instant consentAt, @NotNull Boolean appAccess,
        String note, @NotNull Instant createdAt, Instant endedAt, String endReason, @NotNull Integer version) {}

    static <T> List<T> orEmpty(List<T> l) { return l == null ? List.of() : l; }
    static boolean yes(Boolean b) { return Boolean.TRUE.equals(b); }

}
