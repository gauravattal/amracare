package in.amracare.patient;

import in.amracare.patient.PatientTypes.*;
import io.swagger.v3.oas.annotations.media.Schema;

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
        Boolean confirmedNew) {}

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
        @NotNull Integer version) {}

    public record MergeRequest(@NotNull UUID intoId, @NotBlank @Size(max = 300) String reason) {}

    public record UnmergeRequest(@NotBlank @Size(max = 300) String reason) {}

    /** One line in a search or duplicate list. reasons: why it may be the same person (duplicate check only). */
    public record PatientSummary(
        @NotNull UUID id, @NotNull String number, @NotNull String fullName, Sex sex, Integer ageYears,
        @NotNull Boolean ageEstimated, String phone, String locality, @NotNull Boolean unknown,
        @NotNull Boolean newborn, List<String> reasons) {}

    public record PatientDetail(
        @NotNull UUID id, @NotNull String number, @NotNull String fullName, Sex sex, LocalDate birthDate,
        @NotNull Boolean birthDateEstimated, Integer ageYears, String phone, PhoneRelation phoneRelation,
        String locality, @NotNull Language preferredLanguage, @NotNull List<String> allergies,
        @NotNull Boolean unknown, UUID newbornOfId, UUID mergedIntoId, @NotNull Instant registeredAt,
        @NotNull Integer version) {}

    static <T> List<T> orEmpty(List<T> l) { return l == null ? List.of() : l; }
    static boolean yes(Boolean b) { return Boolean.TRUE.equals(b); }

}
