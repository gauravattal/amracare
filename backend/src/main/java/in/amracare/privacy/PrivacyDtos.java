package in.amracare.privacy;

import jakarta.validation.constraints.*;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** DEV-045 (handbook 9ac). */
public final class PrivacyDtos {
    private PrivacyDtos() {}

    public enum Purpose { CARE, MESSAGES, OFFERS }
    public enum ConsentAction { GIVEN, WITHDRAWN }
    public enum GivenBy { SELF, GUARDIAN, NOMINEE }
    public enum RequestKind { ACCESS, CORRECTION, ERASURE, GRIEVANCE, NOMINEE }
    public enum RequestStatus { OPEN, DONE, REFUSED }
    public enum Lang3 { en, mr, hi }

    /** The hospital's privacy contact and policy. */
    public record PrivacySettings(@NotBlank @Size(max = 100) String officerName,
                                  @NotBlank @Pattern(regexp = "\\+91[6-9][0-9]{9}") String officerPhone,
                                  @NotBlank @Email @Size(max = 120) String officerEmail,
                                  @Pattern(regexp = "https://.+") @Size(max = 200) String website,
                                  @NotNull @Min(3) @Max(30) Integer recordYears,
                                  @NotNull @Min(6) @Max(30) Integer billYears,
                                  @NotBlank @Size(max = 1000) String processors) {}

    /** The current notice: published (version set) or, before the first, AmraCare's template filled in. */
    public record PrivacyNotice(Integer version, Instant publishedAt, String publishedName, @NotNull String en, @NotNull String mr, @NotNull String hi,
                         @NotNull boolean settingsReady) {}
    public record PublishNotice(@NotBlank @Size(min = 200, max = 20000) String en, @NotBlank @Size(min = 200, max = 20000) String mr,
                                @NotBlank @Size(min = 200, max = 20000) String hi) {}

    public record ConsentState(@NotNull Purpose purpose, @NotNull String state, Instant at, Integer noticeVersion, String noticeLang) {}
    public record ConsentEvent(@NotNull UUID id, @NotNull Purpose purpose, @NotNull ConsentAction action, Integer noticeVersion, String noticeLang,
                               @NotNull String channel, @NotNull GivenBy givenBy, String givenByName, @NotNull Instant at, @NotNull String recordedName) {}

    /** At the desk: the notice was given in a language and the patient agreed to care records; offers only if asked. */
    public record RecordConsent(@NotNull Lang3 noticeLang, @NotNull Boolean offers, @NotNull GivenBy givenBy, @Size(max = 100) String givenByName) {}
    public record ChangeConsent(@NotNull Purpose purpose, @NotNull ConsentAction action, Lang3 noticeLang, @NotNull GivenBy givenBy,
                                @Size(max = 100) String givenByName) {}

    public record NewDataRequest(@NotNull RequestKind kind, @NotBlank @Size(max = 2000) String details, @NotNull GivenBy madeBy,
                             @Size(max = 100) String madeByName, @Size(min = 3, max = 200) String identityCheck) {}
    public record DecideRequest(@NotNull RequestStatus outcome, @NotBlank @Size(min = 10, max = 4000) String response,
                         @Size(min = 3, max = 200) String identityCheck) {}

    public record DataRequest(@NotNull UUID id, @NotNull UUID patientId, @NotNull String patientName, @NotNull String patientNumber,
                              @NotNull RequestKind kind, @NotNull String details, @NotNull String channel, @NotNull GivenBy madeBy, String madeByName,
                              String identityCheck, @NotNull Instant receivedAt, @NotNull String receivedName, @NotNull LocalDate dueOn,
                              @NotNull int daysLeft, @NotNull RequestStatus status, String response, Instant decidedAt, String decidedName,
                              LocalDate retainUntil) {}

    /** A patient's privacy at the hospital, for the desk and the patient app. */
    public record PatientPrivacy(@NotNull UUID patientId, @NotNull String patientName, @NotNull String hospital, Integer noticeVersion,
                                 @NotNull boolean noticeGiven, @NotNull boolean restricted, LocalDate eraseAfter,
                                 @NotNull List<ConsentState> consents, @NotNull List<ConsentEvent> history, @NotNull List<DataRequest> requests,
                                 String officerName, String officerPhone, String officerEmail) {}

    /** Patient app: the notice in one language plus the patient's privacy. */
    public record AppPrivacy(@NotNull PatientPrivacy privacy, String notice) {}
    public record AppConsent(@NotNull Purpose purpose, @NotNull ConsentAction action) {}
    public record AppRequest(@NotNull RequestKind kind, @NotBlank @Size(max = 2000) String details) {}
}
