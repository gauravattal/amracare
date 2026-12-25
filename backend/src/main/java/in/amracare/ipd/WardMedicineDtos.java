package in.amracare.ipd;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.*;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** DEV-053 ward medicine orders and the medicine round (handbook 9am). */
public final class WardMedicineDtos {
    private WardMedicineDtos() {}

    @Schema(name = "MedRoute")
    public enum Route { ORAL, IV, IM, SC, SUBLINGUAL, INHALED, TOPICAL, RECTAL, NASAL, EYE, EAR, OTHER }

    @Schema(name = "MedFrequency", description = "OD 08:00; BD 08, 20; TDS 08, 14, 20; QID 06, 12, 18, 22; HS 22:00; Q4H, Q6H, Q8H; STAT once at the start; SOS when needed")
    public enum Frequency { OD, BD, TDS, QID, HS, Q4H, Q6H, Q8H, STAT, SOS }

    @Schema(name = "DoseStatus")
    public enum DoseStatus { GIVEN, HELD, REFUSED, NOT_AVAILABLE }

    @Schema(name = "SlotState", description = "A dose time with no record yet: UPCOMING, DUE (within an hour either side) or OVERDUE")
    public enum SlotState { UPCOMING, DUE, OVERDUE, RECORDED }

    @Schema(name = "NewMedOrder")
    public record NewOrder(@NotBlank @Size(min = 2, max = 120) String drug, @NotBlank @Size(max = 40) String dose, @NotNull Route route,
                           @NotNull Frequency frequency, @Size(max = 300) String instructions,
                           @Schema(description = "First dose from (IST, to the minute); now if left out") Instant startsAt) {}

    @Schema(name = "StopMedOrder")
    public record StopOrder(@NotBlank @Size(min = 3, max = 200) String reason) {}

    @Schema(name = "NewDose", description = "A dose recorded on the round. GIVEN needs the wristband scanned (it must be this patient's) or a reason for not scanning")
    public record NewDose(@Schema(description = "The dose time; leave out for an as-needed (SOS) dose") Instant slotAt, @NotNull DoseStatus status,
                          @Schema(description = "What the scanner read from the patient's wristband") @Size(max = 80) String wristbandCode,
                          @Size(min = 5, max = 200) String overrideReason, @Size(max = 300) String note) {}

    @Schema(name = "MedDose")
    public record Dose(@NotNull UUID id, Instant slotAt, @NotNull DoseStatus status, @NotNull Instant recordedAt, @NotNull String recordedBy,
                       @NotNull Boolean wristbandScanned, String overrideReason, String note) {}

    @Schema(name = "DoseSlot")
    public record Slot(@NotNull Instant at, @NotNull SlotState state, Dose dose) {}

    @Schema(name = "MedOrder")
    public record Order(@NotNull UUID id, @NotNull String drug, @NotNull String dose, @NotNull Route route, @NotNull Frequency frequency, String instructions,
                        @NotNull Instant startsAt, @NotNull Instant orderedAt, @NotNull String orderedBy, Instant stoppedAt, String stopReason,
                        @NotNull List<Slot> slots, @Schema(description = "As-needed doses that day") @NotNull List<Dose> asNeeded) {}

    @Schema(description = "One patient's medicine round for one IST day, with what identifies them")
    public record MedicineRound(@NotNull UUID admissionId, @NotNull String admissionNumber, @NotNull String patientName, @NotNull String patientMrn,
                                String patientSex, Integer patientAge, String bedCode, String wardName,
                                @Schema(description = "What the patient's wristband QR holds") @NotNull String wristbandCode,
                                @NotNull LocalDate day, @NotNull List<Order> orders) {}
}
