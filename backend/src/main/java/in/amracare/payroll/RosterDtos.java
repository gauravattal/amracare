package in.amracare.payroll;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** DEV-077 duty roster and shift swaps (handbook 9bb). Times of day as "HH:mm". */
public final class RosterDtos {
    private RosterDtos() {}

    static final String TIME = "^([01]\\d|2[0-3]):[0-5]\\d$";

    @Schema(name = "Shift", description = "A branch's shift; overnight when it ends at or before its start (it ends the next day)")
    public record Shift(@NotNull UUID id, @NotNull String code, @NotNull String name, @NotNull String startsAt, @NotNull String endsAt,
                        @NotNull Integer breakMinutes, @NotNull Boolean overnight, @NotNull Integer paidMinutes, @NotNull Boolean active, @NotNull Integer version) {}

    @Schema(name = "NewShift")
    public record NewShift(@NotNull @Pattern(regexp = "^[A-Za-z0-9]{1,4}$") String code, @NotNull @Size(min = 2, max = 60) String name,
                           @NotNull @Pattern(regexp = TIME) String startsAt, @NotNull @Pattern(regexp = TIME) String endsAt,
                           @NotNull @Min(0) @Max(240) Integer breakMinutes) {}

    @Schema(name = "ChangeShift", description = "Changes apply to duties planned after; duties already planned keep their times")
    public record ChangeShift(@NotNull @Size(min = 2, max = 60) String name, @NotNull @Pattern(regexp = TIME) String startsAt,
                              @NotNull @Pattern(regexp = TIME) String endsAt, @NotNull @Min(0) @Max(240) Integer breakMinutes,
                              @NotNull Boolean active, @NotNull Integer version) {}

    @Schema(name = "RosterStaff", description = "Someone who can be put on the roster at this branch")
    public record Staff(@NotNull UUID staffId, @NotNull String name, @NotNull List<String> roles, @NotNull Boolean me) {}

    @Schema(name = "DayMinutes")
    public record DayMinutes(@NotNull LocalDate date, @NotNull Integer minutes) {}

    @Schema(name = "Duty", description = "One person on one shift; it belongs to the day the shift starts (EC-51)")
    public record Duty(@NotNull UUID id, @NotNull UUID staffId, @NotNull String staffName, @NotNull LocalDate dutyDate, @NotNull UUID shiftId,
                       @NotNull String shiftCode, @NotNull String shiftName, @NotNull Instant startsAt, @NotNull Instant endsAt, @NotNull Boolean overnight,
                       @NotNull Integer breakMinutes, @NotNull Integer paidMinutes,
                       @NotNull @Schema(description = "Clock minutes on each date, for allowance rules (a night shift has two)") List<DayMinutes> minutesByDate,
                       String unit, String note, @NotNull String source, @NotNull String status) {}

    @Schema(name = "NewDuty")
    public record NewDuty(@NotNull UUID staffId, @NotNull LocalDate dutyDate, @NotNull UUID shiftId, @Size(min = 1, max = 60) String unit,
                          @Size(max = 200) String note) {}

    @Schema(name = "NewDuties", description = "Duties to add together; all or none")
    public record NewDuties(@NotNull @Size(min = 1, max = 200) List<@Valid @NotNull NewDuty> duties) {}

    @Schema(name = "CancelDuty")
    public record CancelDuty(@NotNull @Size(min = 2, max = 200) String reason) {}

    @Schema(name = "ShiftSwapStatus")
    public enum SwapStatus { ASKED, ACCEPTED, DECLINED, APPROVED, REJECTED, WITHDRAWN }

    @Schema(name = "ShiftSwap", description = "A swap: the colleague takes the duty, or the two exchange duties")
    public record Swap(@NotNull UUID id, @NotNull Duty from, @NotNull UUID toStaffId, @NotNull String toStaffName, Duty to, @NotNull String reason,
                       @NotNull SwapStatus status, @NotNull Instant askedAt, Instant decidedAt, String decidedName, String decisionNote,
                       @NotNull Boolean canAnswer, @NotNull Boolean canDecide, @NotNull Boolean canWithdraw) {}

    @Schema(name = "NewShiftSwap")
    public record NewSwap(@NotNull UUID fromDutyId, @NotNull UUID toStaffId, @Schema(description = "The colleague's duty to exchange; none to give the duty away") UUID toDutyId,
                          @NotNull @Size(min = 2, max = 200) String reason) {}

    @Schema(name = "ShiftSwapDecision")
    public record Decision(@Size(max = 200) String note) {}
}
