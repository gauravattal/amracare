package in.amracare.clinical;

import in.amracare.clinical.LabDtos.*;
import in.amracare.identity.*;
import in.amracare.api.Idempotent;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** DEV-033 lab tests, orders and results. LabCatalogue and LabOrders check the permissions. */
@RestController
@Tag(name = "lab", description = "Lab tests and investigations: the list, orders, results and review")
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
class LabController {
    private final LabCatalogue catalogue;
    private final LabOrders orders;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    private final in.amracare.audit.AuditLog audit;

    LabController(LabCatalogue catalogue, LabOrders orders, CurrentUserProvider users, WorkingBranch branch, in.amracare.audit.AuditLog audit) {
        this.audit = audit;
        this.catalogue = catalogue; this.orders = orders; this.users = users; this.branch = branch;
    }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    @GetMapping("/api/lab-tests")
    @Operation(operationId = "searchLabTests", summary = "The hospital's lab tests and investigations, by code or name")
    List<LabTest> tests(@RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "false") boolean includeInactive,
                        @RequestParam(defaultValue = "30") int limit) {
        CurrentUser u = user();
        return catalogue.search(u, branch.current(u), q, includeInactive, limit);
    }

    @PostMapping(value = "/api/lab-tests", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Idempotent
    @Operation(operationId = "addLabTest", summary = "Add a test to the list (LAB_MANAGE)")
    LabTest add(@Valid @RequestBody LabTestInput in) { CurrentUser u = user(); return catalogue.create(u, branch.current(u), in); }

    @PutMapping(value = "/api/lab-tests/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "updateLabTest", summary = "Change a test or switch it off (LAB_MANAGE); the code stays")
    LabTest update(@PathVariable UUID id, @Valid @RequestBody LabTestInput in) { CurrentUser u = user(); return catalogue.update(u, branch.current(u), id, in); }

    @PostMapping("/api/lab-tests/starter")
    @Idempotent
    @Operation(operationId = "addStarterLabTests", summary = "Add AmraCare's starter list of 32 common tests; ones already there are skipped")
    LabStarterResult starter() { CurrentUser u = user(); return catalogue.addStarterList(u, branch.current(u)); }

    @PostMapping(value = "/api/encounters/{id}/lab-orders", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Idempotent
    @Operation(operationId = "orderLabTests", summary = "Order tests on a visit (LAB_ORDER)")
    LabOrder order(@PathVariable UUID id, @Valid @RequestBody NewLabOrder in) { return orders.order(user(), id, in); }

    @GetMapping("/api/encounters/{id}/lab-orders")
    @Operation(operationId = "listVisitLabOrders", summary = "A visit's orders with each test's status and results")
    List<LabOrder> visitOrders(@PathVariable UUID id) { return orders.forEncounter(user(), id); }

    @PostMapping(value = "/api/lab-items/{id}/cancel", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "cancelLabItem", summary = "Cancel a test still waiting for its result, with a reason (LAB_ORDER)")
    LabItem cancel(@PathVariable UUID id, @Valid @RequestBody CancelLabItem in) { return orders.cancel(user(), id, in); }

    @PostMapping(value = "/api/lab-items/{id}/result", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(operationId = "uploadLabResult", summary = "Upload a result (PDF, JPEG or PNG, at most 10 MB). The same uploadId saves once; "
        + "a second result for a test is a correction and needs correctionReason")
    LabItem upload(@PathVariable UUID id, @RequestPart("file") MultipartFile file, @RequestParam String uploadId,
                   @RequestParam(required = false) String summary, @RequestParam(defaultValue = "false") boolean abnormal,
                   @RequestParam(required = false) LocalDate reportedOn, @RequestParam(required = false) String correctionReason) throws IOException {
        if (summary != null && summary.length() > 500) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.BAD_REQUEST, "summary too long");
        if (correctionReason != null && correctionReason.length() > 300) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.BAD_REQUEST, "reason too long");
        if (file.getSize() > LabOrders.MAX_FILE) throw new in.amracare.shared.UserError("lab-file-too-large", "The file is larger than 10 MB.");
        return orders.upload(user(), id, uploadId, file.getBytes(), file.getOriginalFilename(), summary, abnormal, reportedOn, correctionReason);
    }

    @GetMapping(value = "/api/lab-results/{id}/file", produces = {MediaType.APPLICATION_PDF_VALUE, MediaType.IMAGE_JPEG_VALUE, MediaType.IMAGE_PNG_VALUE})
    @Operation(operationId = "getLabResultFile", summary = "A result's file (opening it is audited)")
    ResponseEntity<byte[]> file(@PathVariable UUID id) {
        var f = orders.file(user(), id);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(f.contentType()))
            .header("Content-Disposition", "inline; filename=\"" + f.fileName() + "\"").header("Cache-Control", "no-store").body(f.file());
    }

    @PostMapping(value = "/api/lab-results/{id}/review", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "reviewLabResult", summary = "Mark a result reviewed, with an optional comment (LAB_ORDER)")
    LabItem review(@PathVariable UUID id, @Valid @RequestBody ReviewLabResult in) { return orders.review(user(), id, in); }

    @GetMapping("/api/lab-work/pending")
    @Operation(operationId = "listPendingLabWork", summary = "Tests at the working branch waiting for a result, urgent first")
    List<LabWork> pending() { CurrentUser u = user(); return orders.pending(u, branch.current(u)); }

    @GetMapping("/api/lab-work/to-review")
    @Operation(operationId = "listLabResultsToReview", summary = "Results at the working branch no doctor has reviewed yet, abnormal first")
    List<LabWork> toReview() { CurrentUser u = user(); return orders.toReview(u, branch.current(u)); }

    @GetMapping("/api/patients/{id}/lab-results")
    @Operation(operationId = "listPatientLabResults", summary = "A patient's results, newest first")
    List<LabWork> patientResults(@PathVariable UUID id) {
        CurrentUser u = user();
        var list = orders.patientResults(u, branch.current(u), id);
        audit.recordRead(id, branch.current(u), "lab-results", "treatment");   // DEV-093 (EC-09)
        return list;
    }
}
