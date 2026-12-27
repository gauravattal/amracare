package in.amracare.staff;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** DEV-080 staff licences (handbook 9be). */
public final class LicenceDtos {
    private LicenceDtos() {}

    @Schema(name = "LicenceKind", description = "Nurses need a nursing council licence, pharmacists a pharmacy council one, doctors a medical council registration")
    public enum Kind { NURSING_COUNCIL, PHARMACY_COUNCIL, MEDICAL_COUNCIL }

    @Schema(name = "LicenceState", description = "VALID; DUE_60 within 60 days; DUE_15 within 15 days; EXPIRED (the role is held back); MISSING (none on file)")
    public enum State { VALID, DUE_60, DUE_15, EXPIRED, MISSING }

    @Schema(name = "StaffLicence")
    public record Licence(UUID id, @NotNull UUID staffId, @NotNull String staffName, @NotNull Kind kind, @NotNull String role, String number, String council,
                          LocalDate validUntil, Integer daysLeft, @NotNull State state, @NotNull Boolean roleHeld, String recordedName, Instant recordedAt) {}

    @Schema(name = "NewStaffLicence", description = "A licence or its renewal; the latest of a kind counts")
    public record NewLicence(@NotNull Kind kind, @NotNull @Size(min = 2, max = 40) String number, @NotNull @Size(min = 2, max = 120) String council,
                             @NotNull LocalDate validUntil) {}

    @Schema(name = "MyLicences")
    public record Mine(@NotNull List<Licence> licences, @NotNull List<String> heldRoles) {}
}
