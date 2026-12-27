package in.amracare.reporting;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** DEV-044: the owner dashboard. Money is in rupees as text ("1234.50"), like every other AmraCare API. */
public final class DashboardDtos {
    private DashboardDtos() {}

    public record DashBranch(@NotNull UUID id, @NotNull String name) {}

    /** The figures of a period (or of one day). netBilled = billed − discounts − cancelled; netCollected = collected − refunds. */
    public record DashFigures(@NotNull int newPatients, @NotNull int tokens, @NotNull int seen, @NotNull int noShow, @NotNull int consultations, @NotNull int bills, @NotNull String billed, @NotNull String pharmacy, @NotNull String discounts, @NotNull String cancelled, @NotNull String netBilled, @NotNull String cash, @NotNull String upi, @NotNull String card, @NotNull String collected, @NotNull String refunds, @NotNull String netCollected) {}

    public record DashDay(@NotNull LocalDate date, @NotNull DashFigures figures) {}

    public record DashDoctor(@NotNull UUID doctorId, @NotNull String name, @NotNull int tokens, @NotNull int seen, @NotNull int noShow) {}

    /** What stands at refresh time: dues on final bills and patients' balances held (advances). */
    public record DashStanding(@NotNull String dues, @NotNull int duesBills, @NotNull String advances) {}

    public record DashboardView(@NotNull LocalDate from, @NotNull LocalDate to, @NotNull List<DashBranch> branches, Instant refreshedAt, @NotNull DashFigures totals, @NotNull DashFigures previous, @NotNull List<DashDay> days, @NotNull List<DashDoctor> doctors, @NotNull DashStanding standing) {}

    public record DashRefreshed(Instant refreshedAt) {}

    @Schema(name = "DashBranchRow", description = "DEV-097: one branch's figures for the period, the period before, and what is owed and held now")
    public record DashBranchRow(@NotNull DashBranch branch, @NotNull DashFigures totals, @NotNull DashFigures previous, @NotNull DashStanding standing) {}

    @Schema(name = "DashBranches", description = "DEV-097: every branch the person sees reports for, side by side, and their sum")
    public record DashBranches(@NotNull LocalDate from, @NotNull LocalDate to, Instant refreshedAt, @NotNull List<DashBranchRow> branches, @NotNull DashFigures totals) {}
}
