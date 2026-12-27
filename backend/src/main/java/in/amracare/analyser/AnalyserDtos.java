package in.amracare.analyser;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** DEV-096 lab analysers (handbook 9bl). */
public final class AnalyserDtos {
    private AnalyserDtos() {}

    @Schema(name = "AnalyserProtocol", description = "HL7 v2 (ORU^R01 over MLLP) or ASTM E1381/E1394")
    public enum Protocol { HL7, ASTM }

    @Schema(name = "NewAnalyser")
    public record NewAnalyser(@NotNull @Size(min = 2, max = 60) String name, @NotNull @Size(min = 2, max = 60) String model, @NotNull Protocol protocol) {}

    @Schema(name = "Analyser")
    public record Analyser(@NotNull UUID id, @NotNull String name, @NotNull String model, @NotNull Protocol protocol, @NotNull Boolean active,
                           Instant lastMessageAt, @NotNull Instant createdAt, @NotNull String createdName) {}

    @Schema(name = "AnalyserKey", description = "Shown once: put it in the lab bridge's settings; AmraCare keeps only its fingerprint")
    public record WithKey(@NotNull Analyser analyser, @NotNull String key) {}

    @Schema(name = "AnalyserResultValue")
    public record Value(@NotNull String code, @NotNull String name, @NotNull String value, String units, String range, @NotNull String flag) {}

    @Schema(name = "UnmatchedSpecimen", description = "A specimen an analyser sent whose sample id matched no open test at the branch")
    public record Unmatched(@NotNull UUID id, @NotNull String analyser, @NotNull Instant receivedAt, @NotNull String sampleId, @NotNull List<Value> values) {}

    @Schema(name = "AttachSpecimen", description = "The sample id of the test the specimen belongs to")
    public record Attach(@NotNull @Pattern(regexp = "[0-9A-Fa-f]{10}") String sampleId) {}

    @Schema(name = "AnalyserIngest", description = "What became of a message: each specimen matched or not")
    public record Ingest(@NotNull UUID messageId, @NotNull Integer specimens, @NotNull Integer matched) {}
}
