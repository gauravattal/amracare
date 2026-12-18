package in.amracare.clinical;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** DEV-032: the link a patient gets by message. No sign-in: the 43-character code is the key; 404 says nothing more. */
@RestController
@Tag(name = "prescription-link", description = "A patient's prescription PDF by its secret link")
class PrescriptionLinkController {
    private final PrescriptionDocuments documents;

    PrescriptionLinkController(PrescriptionDocuments documents) { this.documents = documents; }

    @GetMapping(value = "/api/rx/{code}", produces = MediaType.APPLICATION_PDF_VALUE)
    @Operation(operationId = "openPrescriptionLink", summary = "The prescription PDF for a link sent to the patient (30 days)")
    ResponseEntity<byte[]> open(@PathVariable String code) {
        return documents.open(code)
            .map(f -> ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header("Content-Disposition", "inline; filename=\"" + f.filename() + "\"")
                .header("Cache-Control", "no-store").header("X-Robots-Tag", "noindex").header("Referrer-Policy", "no-referrer")
                .body(f.pdf()))
            .orElseGet(() -> ResponseEntity.status(HttpStatus.NOT_FOUND).header("Cache-Control", "no-store").build());
    }
}
