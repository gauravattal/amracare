package in.amracare.ipd;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.*;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** DEV-051 admissions, bed assignments and transfers (handbook 9ak). */
public final class AdmissionDtos {
    private AdmissionDtos() {}

    @Schema(name = "AdmissionStatus")
    public enum AdmissionStatus { ADMITTED, DISCHARGED }

    @Schema(name = "AssignmentEnd", description = "Why a patient left a bed")
    public enum AssignmentEnd { TRANSFER, DISCHARGE }

    public record NewAdmission(@NotNull UUID patientId, @NotNull UUID bedId, @NotNull UUID doctorId,
                               @NotBlank @Size(min = 3, max = 500) String reason, LocalDate expectedDischargeOn) {}

    @Schema(description = "Move the patient to another bed at this branch; the old bed goes to cleaning")
    public record Transfer(@NotNull UUID bedId, @Size(max = 300) String note, @NotNull Integer version) {}

    public record AdmissionChange(@NotNull UUID doctorId, LocalDate expectedDischargeOn, @NotNull Integer version) {}

    public record Stay(@NotNull UUID id, @NotNull UUID bedId, @NotNull String bedCode, @NotNull String wardName, @NotNull String bedClassName,
                       @Schema(description = "The bed class's daily rate now, in rupees") @NotNull String dailyRate,
                       @NotNull Instant startedAt, Instant endedAt, AssignmentEnd endReason, String note) {}

    public record Admission(@NotNull UUID id, @NotNull String number, @NotNull UUID patientId, @NotNull String patientName, @NotNull String patientMrn,
                            String patientSex, Integer patientAge, @NotNull UUID doctorId, @NotNull String doctorName, @NotNull String reason,
                            @NotNull Instant admittedAt, LocalDate expectedDischargeOn, @NotNull AdmissionStatus status, Instant dischargedAt,
                            @Schema(description = "The bed the patient is in now (none once discharged)") Stay currentStay,
                            @NotNull List<Stay> stays, @NotNull Integer version) {}
}
