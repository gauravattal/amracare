package in.amracare.billing;

import in.amracare.api.Idempotent;
import in.amracare.billing.BillingDtos.*;
import in.amracare.identity.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

/** DEV-040 charge master and OPD bills. ChargeMaster and Bills check the permissions. */
@RestController
@Tag(name = "billing", description = "Charge master and OPD bills")
@RequestMapping(value = "/api", produces = MediaType.APPLICATION_JSON_VALUE)
class BillingController {
    private final ChargeMaster charges;
    private final Bills bills;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    BillingController(ChargeMaster charges, Bills bills, CurrentUserProvider users, WorkingBranch branch) {
        this.charges = charges; this.bills = bills; this.users = users; this.branch = branch;
    }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    @GetMapping("/charge-items")
    @Operation(operationId = "listChargeItems", summary = "The charge master, by kind and name")
    List<ChargeItem> list(@RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "false") boolean includeInactive) {
        CurrentUser u = user(); return charges.search(u, branch.current(u), q, includeInactive);
    }

    @PostMapping(value = "/charge-items", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "addChargeItem", summary = "Add a charge (SETTINGS_MANAGE)")
    ResponseEntity<ChargeItem> add(@Valid @RequestBody ChargeInput in) { CurrentUser u = user(); return ResponseEntity.status(201).body(charges.create(u, branch.current(u), in)); }

    @PutMapping(value = "/charge-items/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "updateChargeItem", summary = "Change or switch off a charge; the code stays (SETTINGS_MANAGE)")
    ChargeItem update(@PathVariable UUID id, @Valid @RequestBody ChargeInput in) { CurrentUser u = user(); return charges.update(u, branch.current(u), id, in); }

    @PostMapping("/charge-items/starter")
    @Idempotent
    @Operation(operationId = "addStarterCharges", summary = "Add the starter charges that are not there yet (SETTINGS_MANAGE)")
    StarterResult starter() { CurrentUser u = user(); return charges.addStarter(u, branch.current(u)); }

    @GetMapping("/bills")
    @Operation(operationId = "listBills", summary = "Recent bills at the working branch, or one patient's")
    List<Bill> bills(@RequestParam(required = false) UUID patientId) { CurrentUser u = user(); return bills.list(u, branch.current(u), patientId); }

    @GetMapping("/bills/{id}")
    @Operation(operationId = "getBill", summary = "One bill")
    Bill bill(@PathVariable UUID id) { CurrentUser u = user(); return bills.get(u, branch.current(u), id); }

    @PostMapping(value = "/bills", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "startBill", summary = "Start a draft bill for a patient (BILL_CREATE)")
    ResponseEntity<Bill> start(@Valid @RequestBody NewBill in) { CurrentUser u = user(); return ResponseEntity.status(201).body(bills.create(u, branch.current(u), in)); }

    @PostMapping(value = "/bills/{id}/charges", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "addBillCharge", summary = "Add a charge to a draft; a discount needs BILL_DISCOUNT")
    Bill addCharge(@PathVariable UUID id, @Valid @RequestBody AddCharge in) { CurrentUser u = user(); return bills.addCharge(u, branch.current(u), id, in); }

    @GetMapping("/bills/unbilled-medicines")
    @Operation(operationId = "listUnbilledMedicines", summary = "Medicines given to a patient at the working branch in the last 90 days and not on a bill")
    List<Unbilled> unbilled(@RequestParam UUID patientId) { CurrentUser u = user(); return bills.unbilled(u, branch.current(u), patientId); }

    @PostMapping(value = "/bills/{id}/medicines", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "addBillMedicines", summary = "Add dispensed medicines to a draft (each is on one bill only)")
    Bill addMedicines(@PathVariable UUID id, @Valid @RequestBody AddDispensed in) { CurrentUser u = user(); return bills.addDispensed(u, branch.current(u), id, in); }

    @PostMapping(value = "/bills/{id}/lines/{lineId}/remove", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "removeBillLine", summary = "Take a line off a draft")
    Bill remove(@PathVariable UUID id, @PathVariable UUID lineId, @Valid @RequestBody RemoveLine in) { CurrentUser u = user(); return bills.removeLine(u, branch.current(u), id, lineId, in); }

    @PostMapping(value = "/bills/{id}/finalise", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "finaliseBill", summary = "Give the bill its number; it can no longer change")
    Bill finalise(@PathVariable UUID id, @Valid @RequestBody Finalise in) { CurrentUser u = user(); return bills.finalise(u, branch.current(u), id, in); }

    @PostMapping(value = "/bills/{id}/cancel", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "cancelBill", summary = "Cancel a final bill, keeping its number (BILL_CANCEL)")
    Bill cancel(@PathVariable UUID id, @Valid @RequestBody CancelBill in) { CurrentUser u = user(); return bills.cancel(u, branch.current(u), id, in); }

    @GetMapping(value = "/bills/{id}/print", produces = MediaType.TEXT_HTML_VALUE)
    @Operation(operationId = "printBill", summary = "The bill as a page to print, with the GST summary per rate")
    ResponseEntity<String> print(@PathVariable UUID id) {
        CurrentUser u = user();
        return ResponseEntity.ok().contentType(new MediaType("text", "html", StandardCharsets.UTF_8))
            .header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'").body(bills.page(u, branch.current(u), id));
    }
}
