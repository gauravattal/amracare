package in.amracare.pharmacy;

import in.amracare.pharmacy.StockDtos.BaseUnit;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** DEV-055 ward sub-store par levels and indents (handbook 9ao). Quantities are base units. */
public final class IndentDtos {
    private IndentDtos() {}

    @Schema(name = "IndentStatus")
    public enum Status { OPEN, ISSUED, CANCELLED }

    @Schema(name = "ParInput", description = "Ask for more when usable stock falls below minUnits; ask for enough to reach parUnits")
    public record ParInput(@NotNull UUID locationId, @NotNull UUID itemId, @NotNull UUID supplyLocationId, @Min(0) long minUnits,
                           @Min(1) @Max(1_000_000) long parUnits, Boolean active, Integer version) {}

    @Schema(name = "ParLevel")
    public record Par(@NotNull UUID locationId, @NotNull String locationName, @NotNull UUID itemId, @NotNull String itemName, @NotNull BaseUnit baseUnit,
                      @NotNull UUID supplyLocationId, @NotNull String supplyLocationName, long minUnits, long parUnits, long usable, boolean below,
                      boolean active, int version) {}

    @Schema(name = "IndentRequest", description = "A nurse asks for more of an item for a ward store; the supplying store comes from the par level when there is one")
    public record Request(@NotNull UUID locationId, UUID supplyLocationId, @NotNull UUID itemId, @Min(1) @Max(100_000) long units, @Size(max = 200) String note) {}

    @Schema(name = "IndentIssueLine")
    public record IssueLine(@NotNull UUID lineId, @Min(0) @Max(1_000_000) long units) {}

    @Schema(name = "IndentIssue")
    public record Issue(@NotNull @Size(min = 1, max = 200) List<@Valid IssueLine> lines) {}

    @Schema(name = "IndentCancel")
    public record Cancel(@NotBlank @Size(min = 3, max = 200) String note) {}

    @Schema(name = "IndentLine")
    public record Line(@NotNull UUID id, @NotNull UUID itemId, @NotNull String itemName, @NotNull BaseUnit baseUnit, long requestedUnits, Long issuedUnits,
                       boolean auto, String note, long onHand, long availableAtSupply) {}

    @Schema(name = "Indent")
    public record Indent(@NotNull UUID id, @NotNull String number, @NotNull UUID locationId, @NotNull String locationName, @NotNull UUID supplyLocationId,
                         @NotNull String supplyLocationName, @NotNull Status status, boolean auto, @NotNull Instant createdAt, @NotNull String createdBy,
                         Instant closedAt, String closedBy, String closeNote, @NotNull List<Line> lines) {}
}
