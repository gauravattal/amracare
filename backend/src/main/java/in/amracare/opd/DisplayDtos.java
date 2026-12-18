package in.amracare.opd;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.*;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/** DEV-028 waiting-room displays (handbook 9k). */
public final class DisplayDtos {
    private DisplayDtos() {}

    public enum DisplayLanguage { en, mr, hi }

    public record Display(@NotNull UUID id, @NotNull UUID facilityId, @NotNull String facilityName, @NotNull String name,
                          @NotNull DisplayLanguage language, @NotNull Boolean announce, @NotNull Instant createdAt,
                          @NotNull String createdBy, Instant revokedAt,
                          @Schema(description = "When the display last loaded its board") Instant lastSeenAt) {}

    /** For the branch the user is working at (X-Facility-Id). */
    public record NewDisplay(@NotBlank @Size(max = 80) String name, @NotNull DisplayLanguage language, Boolean announce) {}

    public record DisplayCreated(@NotNull Display display,
                                 @Schema(description = "The secret for the link /display/<code>. Shown only now; only its hash is kept")
                                 @NotNull String code) {}

    /** One doctor's session on the board: numbers only, never names. */
    public record BoardLine(@NotNull String sessionKey, @NotNull String doctorName, @NotNull String specialty, String room,
                            @NotNull LocalDateTime start, @NotNull LocalDateTime end,
                            @Schema(description = "The token with the doctor") Integer nowServing,
                            @Schema(description = "When it was called; changes on every call, also a repeated one") Instant calledAt,
                            @Schema(description = "The next tokens in order (at most 6)") @NotNull List<Integer> next,
                            @NotNull Integer waitingCount, Integer lateMinutes,
                            @Schema(description = "The doctor is away and patients were moved to this doctor") String movedToDoctor,
                            @NotNull Boolean closed) {}

    public record Board(@NotNull String hospital, @NotNull String branch, @NotNull DisplayLanguage language,
                        @NotNull Boolean announce, @Schema(description = "India's time on the server") @NotNull LocalDateTime now,
                        @NotNull List<BoardLine> lines) {}
}
