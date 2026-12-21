package in.amracare.onboarding;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.*;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** DEV-020 data shapes (handbook 9ag). */
public final class OnboardingDtos {
    private OnboardingDtos() {}

    public enum HospitalKind { CLINIC, HOSPITAL, NURSING_HOME, DIAGNOSTIC_CENTRE }
    public enum SignupLang { en, mr, hi }

    // ---------------------------------------------------------------- signup (public)

    public record StartSignup(@NotBlank @Size(min = 2, max = 120) String hospitalName, @NotNull HospitalKind kind,
                              @NotBlank @Size(max = 60) String city, @NotBlank @Size(min = 2, max = 120) String branchName,
                              @NotBlank @Size(min = 2, max = 120) String ownerName, @NotBlank @Size(max = 20) String ownerPhone,
                              @Schema(description = "First part of every staff login name, e.g. saiclinic; made from the name when empty")
                              @Size(max = 20) String code,
                              @Schema(description = "The owner's own login name, e.g. omkar (login: saiclinic.omkar)")
                              @NotBlank @Size(max = 31) String loginName,
                              @NotNull SignupLang lang) {}
    public record SignupStarted(@NotNull UUID signupId, @NotNull String username, @NotNull String phoneEnd, @NotNull Instant expiresAt) {}
    public record FinishSignup(@NotBlank @Size(min = 6, max = 6) String code, @NotBlank @Size(max = 128) String password) {}
    public record SignupFinished(@NotNull String username, @NotNull String hospital, @NotNull String signInUrl) {}

    // ---------------------------------------------------------------- setup (signed in)

    public record SetupStep(@NotNull String key, @NotNull boolean done, @NotNull long count,
                            @Schema(description = "Optional steps do not hold up the start") @NotNull boolean optional) {}
    public record Checklist(@NotNull String hospital, @NotNull String code, @NotNull int done, @NotNull int required, @NotNull List<SetupStep> steps) {}

    public record HospitalDetails(@NotNull String name, @NotNull String code, @NotNull String city, HospitalKind kind, String phone) {}
    public record SaveHospital(@NotBlank @Size(min = 2, max = 120) String name, @NotBlank @Size(max = 60) String city,
                               @NotNull HospitalKind kind, @Size(max = 20) String phone) {}

    public record BranchDetails(@NotNull UUID id, @NotNull String name, String address, String phone, String gstin,
                                String registrationNumber, @NotNull int beds, @NotNull boolean active,
                                @Schema(description = "Patient-number prefix, e.g. SAI1") String mrnPrefix) {}
    public record NewBranch(@NotBlank @Size(min = 2, max = 120) String name, @Size(max = 300) String address, @Size(max = 20) String phone,
                            @Size(max = 15) String gstin, @Size(max = 60) String registrationNumber, @Min(0) @Max(500) Integer beds,
                            @Schema(description = "1–4 capital letters or digits, printed on patient numbers") @NotBlank @Size(max = 4) String mrnPrefix) {}
    public record BranchUpdate(@NotBlank @Size(min = 2, max = 120) String name, @Size(max = 300) String address, @Size(max = 20) String phone,
                               @Size(max = 15) String gstin, @Size(max = 60) String registrationNumber, @NotNull @Min(0) @Max(500) Integer beds,
                               @NotNull Boolean active) {}
    public record BranchMade(@NotNull BranchDetails branch, @Schema(description = "Staff logins given the branch") @NotNull int loginsUpdated) {}

    public record Department(@NotNull UUID id, @NotNull String name, @NotNull boolean active, @NotNull long doctors) {}
    public record SaveDepartment(@NotBlank @Size(min = 2, max = 80) String name, Boolean active) {}
}
