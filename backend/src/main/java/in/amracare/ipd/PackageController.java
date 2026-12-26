package in.amracare.ipd;

import in.amracare.api.Idempotent;
import in.amracare.identity.*;
import in.amracare.ipd.PackageDtos.*;
import in.amracare.ipd.RunningBillDtos.RunningBill;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/** DEV-058 in-patient packages: set-up, on a stay, and absorbing a charge outside one. Packages checks the permissions. */
@RestController
@Tag(name = "ipd", description = "Wards, beds, admissions and discharge")
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
class PackageController {
    private final Packages packages;
    private final RunningBills bills;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    PackageController(Packages packages, RunningBills bills, CurrentUserProvider users, WorkingBranch branch) {
        this.packages = packages; this.bills = bills; this.users = users; this.branch = branch;
    }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    @GetMapping("/api/ipd-packages")
    @Operation(operationId = "listIpdPackages", summary = "The branch's in-patient packages")
    List<PackageDtos.Package> list() { CurrentUser u = user(); return packages.list(u, branch.current(u)); }

    @PutMapping(value = "/api/ipd-packages", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "saveIpdPackage", summary = "Create or change a package; stays that already have it keep its terms (SETTINGS_MANAGE)")
    PackageDtos.Package save(@Valid @RequestBody Input in) { CurrentUser u = user(); return packages.save(u, branch.current(u), in); }

    @PostMapping(value = "/api/admissions/{admissionId}/package", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "applyIpdPackage", summary = "Put a package on the stay, replacing any other; returns the running bill (PATIENT_REGISTER or BILL_CREATE)")
    RunningBill apply(@PathVariable UUID admissionId, @Valid @RequestBody Apply in) {
        CurrentUser u = user(); UUID b = branch.current(u);
        packages.apply(u, b, admissionId, in);
        return bills.forDesk(u, b, admissionId);
    }

    @PostMapping("/api/admissions/{admissionId}/package/remove")
    @Idempotent
    @Operation(operationId = "removeIpdPackage", summary = "Take the package off the stay; returns the running bill")
    RunningBill remove(@PathVariable UUID admissionId) {
        CurrentUser u = user(); UUID b = branch.current(u);
        packages.remove(u, b, admissionId);
        return bills.forDesk(u, b, admissionId);
    }

    @PostMapping(value = "/api/admissions/{admissionId}/charges/{chargeId}/absorb", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "absorbIpdCharge", summary = "EC-41: the hospital bears a charge outside the package (PACKAGE_ABSORB: owners), with a reason")
    RunningBill absorb(@PathVariable UUID admissionId, @PathVariable UUID chargeId, @Valid @RequestBody Absorb in) {
        CurrentUser u = user(); UUID b = branch.current(u);
        packages.absorb(u, b, admissionId, chargeId, in);
        return bills.forDesk(u, b, admissionId);
    }
}
