package in.amracare.ipd;

import in.amracare.api.Idempotent;
import in.amracare.identity.*;
import in.amracare.ipd.ChargeDtos.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/** DEV-054 consumables at the bedside and the patient's in-patient charges. Consumables checks the permissions. */
@RestController
@Tag(name = "ipd", description = "Wards, beds, admissions and discharge")
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
class ConsumableController {
    private final Consumables consumables;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    ConsumableController(Consumables consumables, CurrentUserProvider users, WorkingBranch branch) { this.consumables = consumables; this.users = users; this.branch = branch; }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    @GetMapping("/api/admissions/{admissionId}/charges")
    @Operation(operationId = "listIpdCharges", summary = "An admitted patient's in-patient charge lines and their total (BED_MANAGE or BILL_CREATE)")
    Charges list(@PathVariable UUID admissionId) { CurrentUser u = user(); return consumables.list(u, branch.current(u), admissionId); }

    @PostMapping(value = "/api/admissions/{admissionId}/consumables", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "useConsumable", summary = "A consumable used at the bedside: stock leaves the location and the patient is charged, together (BED_MANAGE)")
    Charges use(@PathVariable UUID admissionId, @Valid @RequestBody ConsumableUse in) { CurrentUser u = user(); return consumables.use(u, branch.current(u), admissionId, in); }

    @PostMapping(value = "/api/admissions/{admissionId}/consumables/{groupId}/undo", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "undoConsumable", summary = "Undo a scan made by mistake, within a day: the stock goes back and reversing lines are written (BED_MANAGE)")
    Charges undo(@PathVariable UUID admissionId, @PathVariable UUID groupId, @Valid @RequestBody ConsumableUndo in) {
        CurrentUser u = user(); return consumables.undo(u, branch.current(u), admissionId, groupId, in);
    }

    @GetMapping("/api/bedside-stock")
    @Operation(operationId = "listBedsideStock", summary = "Consumables with usable stock at a location of the branch, to choose by hand (BED_MANAGE)")
    List<BedsideItem> usable(@RequestParam UUID locationId, @RequestParam(required = false) String q) {
        CurrentUser u = user(); return consumables.usable(u, branch.current(u), locationId, q);
    }
}
