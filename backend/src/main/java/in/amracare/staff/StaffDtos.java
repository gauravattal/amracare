package in.amracare.staff;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.*;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** DEV-021 data shapes (handbook 9ah). */
public final class StaffDtos {
    private StaffDtos() {}

    /** The hospital roles a staff login can have (Keycloak realm roles of the same names). */
    public enum StaffRole { reception, doctor, nurse, pharmacist, billing, admin, owner }
    public enum StaffStatus { INVITED, ACTIVE, DISABLED }
    public enum StaffLang { en, mr, hi }

    public record StaffMember(@NotNull UUID id, @NotNull String username, @NotNull String fullName, @NotNull String phone,
                              @NotNull List<StaffRole> roles, @NotNull List<UUID> branchIds, @NotNull StaffStatus status,
                              UUID doctorId, String doctorName, String disabledReason,
                              @Schema(description = "When the newest unused invitation link stops working") Instant linkExpiresAt,
                              @NotNull Instant createdAt, @NotNull String createdName, Instant updatedAt, String updatedName,
                              @NotNull int version, @Schema(description = "This is the signed-in user") @NotNull boolean me) {}

    public record InviteStaff(@NotBlank @Size(min = 2, max = 120) String fullName, @NotBlank @Size(max = 20) String phone,
                              @Schema(description = "Second part of the login name: <hospital short name>.<this>")
                              @NotBlank @Size(max = 31) String loginName,
                              @NotEmpty @Size(max = 7) List<@NotNull StaffRole> roles, @NotEmpty List<@NotNull UUID> branchIds,
                              @Schema(description = "The doctor this login is (needs the doctor role)") UUID doctorId,
                              @NotNull StaffLang lang) {}

    public record UpdateStaff(@NotBlank @Size(min = 2, max = 120) String fullName, @NotBlank @Size(max = 20) String phone,
                              @NotEmpty @Size(max = 7) List<@NotNull StaffRole> roles, @NotEmpty List<@NotNull UUID> branchIds,
                              UUID doctorId, @NotNull Integer version) {}

    public record DisableStaff(@NotBlank @Size(min = 5, max = 300) String reason) {}
    public record SendLink(@NotNull StaffLang lang) {}

    public record StaffChange(@NotNull Instant at, @NotNull String action, @NotNull String byName, @NotNull Map<String, Object> details) {}
}
