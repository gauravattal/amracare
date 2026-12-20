package in.amracare.devices;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.*;

import java.time.Instant;
import java.util.UUID;

/** DEV-046 devices (handbook 9z). */
public final class DeviceDtos {
    private DeviceDtos() {}

    @Schema(name = "DeviceKind")
    public enum Kind { COUNTER, TABLET, PHONE, OTHER }

    @Schema(name = "DeviceState", description = "NONE: this browser is not registered; UNKNOWN: its registration is not this hospital's")
    public enum State { NONE, UNKNOWN, ACTIVE, REVOKED }

    public record CodeRequest(@NotBlank @Size(max = 60) String name, @NotNull Kind kind) {}

    @Schema(description = "A one-time code to type on the new device within 10 minutes")
    public record NewCode(@NotNull String code, @NotNull Instant expiresAt, @NotNull String name, @NotNull Kind kind) {}

    public record Register(@NotBlank @Size(max = 20) String code, @Size(max = 300) String userAgent) {}

    @Schema(description = "Keep the credential on this device only and send it as the X-Device header; it is never shown again")
    public record Registered(@NotNull UUID deviceId, @NotNull String credential, @NotNull String name, @NotNull Kind kind, @NotNull UUID facilityId,
                             @Schema(description = "DEV-043: the device's two-character code; its offline series are bill:<code> (B<code>) and receipt:<code> (R<code>)")
                             String seriesCode) {}

    @Schema(description = "This device's state. wipe: delete everything AmraCare keeps on it, report it, then sign out")
    public record ThisDevice(@NotNull State state, UUID deviceId, String name, boolean required, boolean wipe,
                             @Schema(description = "DEV-043: the device's offline series code (ACTIVE only)") String seriesCode,
                             @Schema(description = "DEV-043: the branch it is registered for (ACTIVE only)") UUID facilityId) {}

    public record Device(@NotNull UUID id, @NotNull UUID facilityId, @NotNull String name, @NotNull Kind kind, @NotNull State state,
                         @NotNull Instant registeredAt, @NotNull String registeredName, Instant lastSeenAt, String lastSeenName,
                         Instant revokedAt, String revokedName, String revokeReason, Instant wipedAt, String userAgent) {}

    public record Revoke(@NotBlank @Size(max = 200) String reason) {}

    public record DeviceSettings(@Schema(description = "Staff may use AmraCare only from registered devices") boolean required) {}
}
