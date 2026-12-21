package in.amracare.selfreg;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.UUID;

/** DEV-024 data shapes (handbook 9ai). */
public final class SelfRegDtos {
    private SelfRegDtos() {}

    public record SelfRegLink(@NotNull UUID id, @NotNull UUID facilityId, @NotNull String name, @NotNull Instant createdAt,
                              Instant lastSeenAt, Instant revokedAt, @NotNull long registrations) {}
    public record NewSelfRegLink(@NotBlank @Size(max = 80) String name) {}
    public record SelfRegLinkCreated(@NotNull SelfRegLink link,
                                     @Schema(description = "The form's address, for the QR poster; shown only now") @NotNull String url) {}
}
