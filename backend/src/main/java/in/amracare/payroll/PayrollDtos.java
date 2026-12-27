package in.amracare.payroll;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.*;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** DEV-079 payroll (handbook 9bd). Money as rupees text. */
public final class PayrollDtos {
    private PayrollDtos() {}

    static final String RUPEES = "^\\d{1,9}(\\.\\d{1,2})?$";
    static final String MONTH = "^\\d{4}-(0[1-9]|1[0-2])$";

    @Schema(name = "PayrollProration", description = "EC-53: pay a part month by the days in the month (CALENDAR) or by 30 (FIXED_30)")
    public enum Proration { CALENDAR, FIXED_30 }

    @Schema(name = "PayrollSetting")
    public record Setting(@NotNull Proration proration, @NotNull Boolean pf, @NotNull Boolean esi, @NotNull Boolean pt, @NotNull Boolean tds, @NotNull Integer version) {}

    @Schema(name = "PayrollStaff", description = "A staff member's payroll details and current salary")
    public record Staff(@NotNull UUID staffId, @NotNull String name, String sex, LocalDate joinedOn, LocalDate leftOn, String pan, String uan,
                        @NotNull Integer version, String basic, String hra, String other, LocalDate salaryFrom) {}

    @Schema(name = "SavePayrollStaff")
    public record SaveStaff(@NotNull @Pattern(regexp = "^(MALE|FEMALE)$") String sex, @NotNull LocalDate joinedOn, LocalDate leftOn,
                            @Pattern(regexp = "^[A-Z]{5}[0-9]{4}[A-Z]$") String pan, @Pattern(regexp = "^[0-9]{12}$") String uan, @NotNull Integer version) {}

    @Schema(name = "NewSalary", description = "A salary from the first of a month; it replaces the earlier one from then")
    public record NewSalary(@NotNull @Pattern(regexp = MONTH) String from, @NotNull @Pattern(regexp = RUPEES) String basic,
                            @NotNull @Pattern(regexp = RUPEES) String hra, @NotNull @Pattern(regexp = RUPEES) String other) {}

    @Schema(name = "Payslip")
    public record Payslip(@NotNull UUID id, @NotNull UUID staffId, @NotNull String name, @NotNull String month, @NotNull Integer daysInMonth,
                          @NotNull Integer divisor, @NotNull Integer payableDays, @NotNull Integer workedMinutes, @NotNull String basic, @NotNull String hra,
                          @NotNull String other, @NotNull String gross, @NotNull String pf, @NotNull String esi, @NotNull String pt, @NotNull String tds,
                          @NotNull String net, @NotNull String status) {}

    @Schema(name = "PayrollRunStatus")
    public enum RunStatus { DRAFT, APPROVED, DISCARDED }

    @Schema(name = "PayrollRun")
    public record Run(@NotNull UUID id, @NotNull String month, @NotNull RunStatus status, @NotNull Proration proration, @NotNull String gross, @NotNull String net,
                      @NotNull String createdName, @NotNull Instant createdAt, String decidedName, Instant decidedAt,
                      @NotNull @Schema(description = "Staff left out: no salary, or no payroll details") List<String> skipped, @NotNull List<Payslip> payslips) {}

    @Schema(name = "NewPayrollRun")
    public record NewRun(@NotNull @Pattern(regexp = MONTH) String month) {}
}
