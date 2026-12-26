package in.amracare.ipd;

import in.amracare.api.Idempotent;
import in.amracare.documents.RenderedDocument;
import in.amracare.identity.*;
import in.amracare.ipd.DischargeDtos.*;
import in.amracare.shared.Lang;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/** DEV-059 the discharge summary, signing it (which discharges) and its documents. Discharges checks the permissions. */
@RestController
@Tag(name = "ipd", description = "Wards, beds, admissions and discharge")
@RequestMapping("/api/admissions/{admissionId}/discharge")
class DischargeController {
    private final Discharges discharges;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    DischargeController(Discharges discharges, CurrentUserProvider users, WorkingBranch branch) { this.discharges = discharges; this.users = users; this.branch = branch; }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "getDischarge", summary = "The discharge summary as written so far, or signed, and its documents (DISCHARGE_SIGN or PATIENT_READ_CLINICAL)")
    Summary get(@PathVariable UUID admissionId) { CurrentUser u = user(); return discharges.get(u, branch.current(u), admissionId); }

    @PutMapping(value = "/draft", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "saveDischargeDraft", summary = "Save the discharge summary as a new draft version (DISCHARGE_SIGN)")
    Summary draft(@PathVariable UUID admissionId, @Valid @RequestBody Draft in) { CurrentUser u = user(); return discharges.draft(u, branch.current(u), admissionId, in); }

    @PostMapping(value = "/sign", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "signDischarge", summary = "Sign the summary and discharge the patient: normal, against medical advice, absconded or death (DISCHARGE_SIGN)")
    Summary sign(@PathVariable UUID admissionId, @Valid @RequestBody Sign in) { CurrentUser u = user(); return discharges.sign(u, branch.current(u), admissionId, in); }

    @GetMapping(value = "/documents/{kind}.pdf", produces = MediaType.APPLICATION_PDF_VALUE)
    @Operation(operationId = "getDischargeDocumentPdf", summary = "A document of the signed discharge as PDF, in en, mr or hi")
    ResponseEntity<byte[]> pdf(@PathVariable UUID admissionId, @PathVariable Doc kind, @RequestParam(defaultValue = "en") String lang) {
        CurrentUser u = user();
        RenderedDocument r = discharges.pdf(u, branch.current(u), admissionId, kind, Lang.of(lang));
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename(kind.name().toLowerCase() + ".pdf").build().toString())
            .header(HttpHeaders.CACHE_CONTROL, "no-store").contentType(MediaType.APPLICATION_PDF).body(r.pdf());
    }

    @GetMapping(value = "/documents/{kind}.html", produces = MediaType.TEXT_HTML_VALUE)
    @Operation(operationId = "getDischargeDocumentHtml", summary = "A document of the signed discharge as HTML, for the screen")
    ResponseEntity<String> html(@PathVariable UUID admissionId, @PathVariable Doc kind, @RequestParam(defaultValue = "en") String lang) {
        CurrentUser u = user();
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").contentType(new MediaType("text", "html", java.nio.charset.StandardCharsets.UTF_8))
            .body(discharges.html(u, branch.current(u), admissionId, kind, Lang.of(lang)));
    }
}
