package in.amracare.dataexport;

import in.amracare.api.Idempotent;
import in.amracare.dataexport.ExportDtos.*;
import in.amracare.identity.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/** DEV-049 (EC-69): bulk export of patient data, owners only (handbook 9af). */
@RestController
@Tag(name = "exports", description = "Bulk export of patient data: owners only, a reason, a watermark and an alert every time")
@RequestMapping("/api/exports")
class ExportController {
    private final Exports exports;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    ExportController(Exports exports, CurrentUserProvider users, WorkingBranch branch) { this.exports = exports; this.users = users; this.branch = branch; }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    @GetMapping(value = "/settings", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "getExportSettings", summary = "Where export alerts go (DATA_EXPORT)")
    ExportSettings settings() { CurrentUser u = user(); return exports.settings(u, branch.current(u)); }

    @PutMapping(value = "/settings", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "saveExportSettings", summary = "Set the mobile for export alerts; a change alerts the old and the new number")
    ExportSettings saveSettings(@Valid @RequestBody SaveExportSettings in) { CurrentUser u = user(); return exports.saveSettings(u, branch.current(u), in); }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "listExports", summary = "This hospital's exports, newest first (DATA_EXPORT)")
    List<DataExport> list() { CurrentUser u = user(); return exports.list(u, branch.current(u)); }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "createExport", summary = "Ask for an export with a reason; the alert goes to the alert mobile at once; download within 15 minutes")
    DataExport create(@Valid @RequestBody NewExport in) { CurrentUser u = user(); return exports.create(u, branch.current(u), in); }

    @GetMapping(value = "/{id}/file", produces = "text/csv")
    @Operation(operationId = "downloadExport", summary = "The watermarked CSV: once, within 15 minutes, by the owner who asked",
        responses = @ApiResponse(responseCode = "200", content = @Content(mediaType = "text/csv", schema = @Schema(type = "string", format = "binary"))))
    ResponseEntity<byte[]> download(@PathVariable UUID id) {
        CurrentUser u = user();
        var f = exports.download(u, branch.current(u), id);
        return ResponseEntity.ok()
            .contentType(new MediaType("text", "csv", java.nio.charset.StandardCharsets.UTF_8))
            .header("Content-Disposition", ContentDisposition.attachment().filename(f.fileName()).build().toString())
            .header("X-Export-Ref", f.ref())
            .cacheControl(CacheControl.noStore())
            .body(f.bytes());
    }
}
