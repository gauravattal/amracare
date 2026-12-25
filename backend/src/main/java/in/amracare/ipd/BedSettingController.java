package in.amracare.ipd;

import in.amracare.api.Idempotent;
import in.amracare.identity.*;
import in.amracare.ipd.ChargeDtos.Setting;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

/** DEV-056 the branch's bed-day rule. BedCharges checks the permissions. */
@RestController
@Tag(name = "ipd", description = "Wards, beds, admissions and discharge")
@RequestMapping(value = "/api/ipd-settings", produces = MediaType.APPLICATION_JSON_VALUE)
class BedSettingController {
    private final BedCharges charges;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    BedSettingController(BedCharges charges, CurrentUserProvider users, WorkingBranch branch) { this.charges = charges; this.users = users; this.branch = branch; }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    @GetMapping
    @Operation(operationId = "getIpdSetting", summary = "How the working branch counts bed days (SETTINGS_MANAGE, BED_MANAGE or BILL_CREATE)")
    Setting get() { CurrentUser u = user(); return charges.setting(u, branch.current(u)); }

    @PutMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "saveIpdSetting", summary = "Set how bed days are counted; new admissions use it, stays already begun keep theirs (SETTINGS_MANAGE)")
    Setting save(@Valid @RequestBody Setting in) { CurrentUser u = user(); return charges.save(u, branch.current(u), in); }
}
