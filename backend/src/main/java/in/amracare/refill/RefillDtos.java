package in.amracare.refill;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** DEV-091 refills (handbook 9bh). */
public final class RefillDtos {
    private RefillDtos() {}

    @Schema(name = "RefillState", description = "REQUESTED by the patient; APPROVED or DECLINED by a doctor; READY at the pharmacy; COLLECTED; CANCELLED by the patient before a doctor decided")
    public enum State { REQUESTED, APPROVED, DECLINED, READY, COLLECTED, CANCELLED }

    @Schema(name = "RefillStep")
    public record Step(@NotNull State state, @NotNull Instant at, @NotNull String by, String text) {}

    @Schema(name = "Refill")
    public record Refill(@NotNull UUID id, @NotNull UUID prescriptionId, @NotNull Integer version, @NotNull String patientName, String patientNumber,
                         @NotNull String hospital, @NotNull String branch, String doctorName, @NotNull Instant prescribedAt, @NotNull List<String> medicines,
                         @NotNull State state, String note, @NotNull Instant requestedAt, @NotNull List<Step> steps) {}

    @Schema(name = "NewRefill")
    public record NewRefill(@Size(max = 300) String note) {}

    @Schema(name = "RefillDecision")
    public record Decision(@Size(max = 300) String note) {}

    @Schema(name = "RefillDecline")
    public record Decline(@NotBlank @Size(min = 5, max = 300) String reason) {}
}
