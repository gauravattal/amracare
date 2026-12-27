package in.amracare.tally;

import in.amracare.api.Idempotent;
import in.amracare.identity.CurrentUser;
import in.amracare.identity.CurrentUserProvider;
import in.amracare.identity.TokenClaims;
import in.amracare.identity.WorkingBranch;
import in.amracare.tally.TallyDtos.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** DEV-082 Tally export (handbook 9bf). */
@RestController
@Tag(name = "tally")
class TallyController {
    private final Tally tally;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    TallyController(Tally tally, CurrentUserProvider users, WorkingBranch branch) { this.tally = tally; this.users = users; this.branch = branch; }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    @GetMapping(value = "/api/tally/settings", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "getTallySetting", summary = "The Tally company and ledger names (defaults until saved)")
    Setting setting() { CurrentUser u = user(); return tally.setting(u, branch.current(u)); }

    @PutMapping(value = "/api/tally/settings", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "saveTallySetting", summary = "Change the Tally company and ledger names")
    Setting save(@Valid @RequestBody Setting in) { CurrentUser u = user(); return tally.saveSetting(u, branch.current(u), in); }

    @GetMapping(value = "/api/tally/preview", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "previewTallyExport", summary = "What an export of the period at the working branch would hold, and any problems")
    Preview preview(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from, @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        CurrentUser u = user(); return tally.preview(u, branch.current(u), from, to);
    }

    @PostMapping(value = "/api/tally/exports", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "createTallyExport", summary = "Export a period (at most three months); refused if part of it was exported before, unless again")
    Export export(@Valid @RequestBody NewExport in) { CurrentUser u = user(); return tally.export(u, branch.current(u), in); }

    @GetMapping(value = "/api/tally/exports", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "listTallyExports", summary = "Periods exported at the working branch, newest first")
    List<Export> list() { CurrentUser u = user(); return tally.list(u, branch.current(u)); }

    @GetMapping(value = "/api/tally/exports/{id}/{part:masters|vouchers}", produces = MediaType.APPLICATION_XML_VALUE)
    @Operation(operationId = "tallyExportFile", summary = "The masters (ledgers, import first) or vouchers file of an export, as Tally XML")
    ResponseEntity<String> file(@PathVariable UUID id, @PathVariable String part) {
        CurrentUser u = user();
        String xml = tally.file(u, branch.current(u), id, part);
        return ResponseEntity.ok().contentType(new MediaType("application", "xml", java.nio.charset.StandardCharsets.UTF_8))
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"amracare-tally-" + part + "-" + id.toString().substring(0, 8) + ".xml\"").body(xml);
    }
}
