package in.amracare.supportaccess;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.*;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** DEV-048 (handbook 9ae). */
public final class SupportDtos {
    private SupportDtos() {}

    public enum SupportScope { SYSTEM, PATIENTS }

    // ---- the hospital's owner
    public record NewSupportGrant(@NotBlank @Size(min = 5, max = 300) String reason, @NotNull SupportScope scope,
                           @Schema(description = "1, 4, 8, 24 or 72") @NotNull @Min(1) @Max(72) Integer hours) {}
    public record SupportGrant(@NotNull UUID id, @NotNull String reason, @NotNull SupportScope scope, @NotNull Instant createdAt, @NotNull String createdName,
                        @NotNull Instant endsAt, Instant claimedAt, String claimedName, Instant revokedAt, Instant lastUsedAt,
                        @Schema(description = "ACTIVE (code not used yet or engineer working), ENDED or REVOKED") @NotNull String state) {}
    public record SupportGrantCreated(@NotNull SupportGrant grant, @Schema(description = "Give this to AmraCare support; shown only now") @NotNull String code) {}
    public record SupportActivity(@NotNull Instant at, @NotNull String engineer, @NotNull String action, @NotNull Map<String, Object> details) {}

    // ---- the support engineer
    public record SupportClaim(@NotBlank @Size(max = 20) String code) {}
    public record SupportSession(@NotNull UUID grantId, @NotNull String hospital, @NotNull String reason, @NotNull SupportScope scope, @NotNull Instant endsAt) {}
    public record SupportCount(@NotNull String name, @NotNull long count) {}
    public record SupportOverview(@NotNull String hospital, @NotNull List<String> branches, @NotNull long patients, @NotNull List<SupportCount> devices,
                           @NotNull long tokensToday, @NotNull long appointmentsNext7Days, @NotNull long billsLast7Days,
                           @NotNull List<SupportCount> numberSeries, @NotNull Map<String, String> settings) {}
    public record SupportFailedMessage(@NotNull Instant at, @NotNull String template, @NotNull String status, String channel, String error,
                                @Schema(description = "Last 4 digits only") @NotNull String phoneEnd) {}
    public record SupportMessages(@NotNull List<SupportCount> byStatus, @NotNull List<SupportFailedMessage> recentFailures) {}
    public record SupportAuditLine(@NotNull Instant at, @NotNull String action, @NotNull String entityType, @NotNull List<String> actorRoles) {}
    public record SupportPatient(@NotNull UUID id, @NotNull String number, @NotNull String fullName, @NotNull String sex, Integer ageYears,
                              @NotNull String preferredLanguage, @NotNull boolean hasPhone, @NotNull boolean merged, @NotNull Instant registeredAt) {}
}
