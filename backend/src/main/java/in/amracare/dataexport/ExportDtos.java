package in.amracare.dataexport;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.UUID;

/** DEV-049 data shapes (handbook 9af). */
public final class ExportDtos {
    private ExportDtos() {}

    public enum ExportKind { PATIENTS }
    public enum ExportLang { en, mr, hi }
    public enum ExportState { READY, DOWNLOADED, EXPIRED }

    @Schema(description = "Where export alerts go; configured is false until an owner sets it")
    public record ExportSettings(@NotNull boolean configured, String alertName, String alertPhone, ExportLang alertLang,
                                 Instant updatedAt, String updatedName) {}
    public record SaveExportSettings(@NotBlank @Size(max = 100) String alertName, @NotBlank @Size(max = 20) String alertPhone,
                                     @NotNull ExportLang alertLang) {}

    public record NewExport(@NotNull ExportKind kind, @NotNull Boolean withContact,
                            @Schema(description = "Only patients registered at this branch; empty for all branches") UUID branchId,
                            @NotBlank @Size(min = 10, max = 300) String reason) {}

    public record DataExport(@NotNull UUID id, @NotNull String ref, @NotNull ExportKind kind, @NotNull boolean withContact,
                             UUID branchId, String branchName, @NotNull String reason, @NotNull Instant createdAt,
                             @NotNull String createdName, @NotNull Instant expiresAt,
                             @Schema(description = "Last 4 digits of the mobile the alert went to") @NotNull String alertPhoneEnd,
                             Instant downloadedAt, Integer rowCount, String fileSha256, @NotNull ExportState state,
                             @Schema(description = "Asked for by the signed-in user: only they can download it") @NotNull boolean mine) {}
}
