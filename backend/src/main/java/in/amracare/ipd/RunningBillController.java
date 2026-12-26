package in.amracare.ipd;

import in.amracare.api.Idempotent;
import in.amracare.identity.*;
import in.amracare.ipd.RunningBillDtos.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/** DEV-057 the running bill, low deposits and the family's link at the desk. RunningBills checks the permissions. */
@RestController
@Tag(name = "ipd", description = "Wards, beds, admissions and discharge")
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
class RunningBillController {
    private final RunningBills bills;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    RunningBillController(RunningBills bills, CurrentUserProvider users, WorkingBranch branch) { this.bills = bills; this.users = users; this.branch = branch; }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    @GetMapping("/api/admissions/{admissionId}/running-bill")
    @Operation(operationId = "getRunningBill", summary = "What the stay has cost so far against the deposit held (PATIENT_REGISTER, BILL_CREATE, PAYMENT_COLLECT or BED_MANAGE)")
    RunningBill get(@PathVariable UUID admissionId) { CurrentUser u = user(); return bills.forDesk(u, branch.current(u), admissionId); }

    @GetMapping("/api/ipd/low-deposits")
    @Operation(operationId = "listLowDeposits", summary = "Patients at the working branch whose deposit has fallen below the level")
    List<LowDeposit> low() { CurrentUser u = user(); return bills.lowDeposits(u, branch.current(u)); }

    @GetMapping("/api/admissions/{admissionId}/family-links")
    @Operation(operationId = "listFamilyLinks", summary = "The links to the running bill sent to the family (PATIENT_REGISTER, BILL_CREATE or PAYMENT_COLLECT)")
    List<FamilyLink> links(@PathVariable UUID admissionId) { CurrentUser u = user(); return bills.links(u, branch.current(u), admissionId); }

    @PostMapping(value = "/api/admissions/{admissionId}/family-links", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "sendFamilyLink", summary = "Send the family a link to the running bill by WhatsApp or SMS; only its SHA-256 is kept")
    FamilyLink send(@PathVariable UUID admissionId, @Valid @RequestBody NewFamilyLink in) { CurrentUser u = user(); return bills.sendLink(u, branch.current(u), admissionId, in); }

    @PostMapping("/api/admissions/{admissionId}/family-links/{linkId}/stop")
    @Idempotent
    @Operation(operationId = "stopFamilyLink", summary = "Stop a family link: it shows nothing from now on")
    FamilyLink stop(@PathVariable UUID admissionId, @PathVariable UUID linkId) { CurrentUser u = user(); return bills.stopLink(u, branch.current(u), admissionId, linkId); }
}
