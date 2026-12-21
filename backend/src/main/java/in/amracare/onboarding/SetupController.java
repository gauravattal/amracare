package in.amracare.onboarding;

import in.amracare.api.Idempotent;
import in.amracare.identity.*;
import in.amracare.onboarding.OnboardingDtos.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/** DEV-020: setting up the hospital after signup (SETTINGS_MANAGE; handbook 9ag). */
@RestController
@Tag(name = "setup", description = "The setup checklist, hospital details, branches and departments")
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
class SetupController {
    private final Setup setup;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    SetupController(Setup setup, CurrentUserProvider users, WorkingBranch branch) { this.setup = setup; this.users = users; this.branch = branch; }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    @GetMapping("/api/setup")
    @Operation(operationId = "getSetupChecklist", summary = "What is set up and what is left")
    Checklist checklist() { CurrentUser u = user(); return setup.checklist(u, branch.current(u)); }

    @GetMapping("/api/setup/hospital")
    @Operation(operationId = "getHospitalDetails", summary = "The hospital's name, short name, city, kind and phone")
    HospitalDetails hospital() { CurrentUser u = user(); return setup.hospital(u, branch.current(u)); }

    @PutMapping(value = "/api/setup/hospital", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "saveHospitalDetails", summary = "Change the hospital's name, city, kind and phone (the short name never changes)")
    HospitalDetails saveHospital(@Valid @RequestBody SaveHospital in) { CurrentUser u = user(); return setup.saveHospital(u, branch.current(u), in); }

    @GetMapping("/api/setup/branches")
    @Operation(operationId = "listBranchDetails", summary = "All branches with their details")
    List<BranchDetails> branches() { CurrentUser u = user(); return setup.branches(u, branch.current(u)); }

    @PostMapping(value = "/api/setup/branches", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "addBranch", summary = "Add a branch with its patient-number prefix; owners (and you) get it after signing in again")
    BranchMade addBranch(@Valid @RequestBody NewBranch in) { CurrentUser u = user(); return setup.addBranch(u, branch.current(u), in); }

    @PutMapping(value = "/api/setup/branches/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "updateBranch", summary = "Change a branch's details, or close it (not the last one)")
    BranchDetails updateBranch(@PathVariable UUID id, @Valid @RequestBody BranchUpdate in) { CurrentUser u = user(); return setup.updateBranch(u, branch.current(u), id, in); }

    @GetMapping("/api/departments")
    @Operation(operationId = "listDepartments", summary = "Departments with their number of doctors (SCHEDULE_READ)")
    List<Department> departments() { CurrentUser u = user(); return setup.departments(u, branch.current(u)); }

    @PostMapping(value = "/api/departments", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "addDepartment", summary = "Add a department")
    Department addDepartment(@Valid @RequestBody SaveDepartment in) { CurrentUser u = user(); return setup.addDepartment(u, branch.current(u), in); }

    @PutMapping(value = "/api/departments/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "updateDepartment", summary = "Rename a department or close it")
    Department updateDepartment(@PathVariable UUID id, @Valid @RequestBody SaveDepartment in) { CurrentUser u = user(); return setup.updateDepartment(u, branch.current(u), id, in); }
}
