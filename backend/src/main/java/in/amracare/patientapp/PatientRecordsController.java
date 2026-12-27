package in.amracare.patientapp;

import in.amracare.identity.PatientClaims;
import in.amracare.identity.PatientUser;
import in.amracare.identity.TokenClaims;
import in.amracare.patientapp.AppDtos.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/** DEV-090: records, prescriptions and bills in the patient app. Only patient-app tokens; the phone comes from the verified token. */
@RestController
@Tag(name = "patient-records", description = "A record's visits, prescriptions, lab reports and bills, and paying a bill by UPI")
class PatientRecordsController {
    private final PatientApp app;
    private final LoginDeletions deletions;
    PatientRecordsController(PatientApp app, LoginDeletions deletions) { this.app = app; this.deletions = deletions; }

    private static PatientUser patient() {
        if (!(SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken jwt))
            throw new TokenClaims.InvalidToken("no signed-in patient");
        return PatientClaims.toPatient(jwt.getToken().getClaims());
    }

    @GetMapping(value = "/api/patient/records/{patientId}/visits", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "myVisits", summary = "OPD visits on the record, newest first")
    List<Visit> visits(@PathVariable UUID patientId) { return app.visits(patient(), patientId); }

    @GetMapping(value = "/api/patient/records/{patientId}/visits/{visitId}", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "myVisit", summary = "A visit: the doctor's signed note for the patient, the prescription in force, tests and vitals")
    VisitDetail visit(@PathVariable UUID patientId, @PathVariable UUID visitId) { return app.visit(patient(), patientId, visitId); }

    @GetMapping(value = "/api/patient/records/{patientId}/prescriptions/{prescriptionId}/pdf", produces = MediaType.APPLICATION_PDF_VALUE)
    @Operation(operationId = "myPrescriptionPdf", summary = "The prescription in force as a PDF")
    ResponseEntity<byte[]> pdf(@PathVariable UUID patientId, @PathVariable UUID prescriptionId) { return file(app.prescriptionPdf(patient(), patientId, prescriptionId)); }

    @GetMapping(value = "/api/patient/records/{patientId}/lab-results/{resultId}/file", produces = MediaType.ALL_VALUE)
    @Operation(operationId = "myLabReport", summary = "A lab report the doctor has seen")
    ResponseEntity<byte[]> report(@PathVariable UUID patientId, @PathVariable UUID resultId) { return file(app.labReport(patient(), patientId, resultId)); }

    @GetMapping(value = "/api/patient/records/{patientId}/bills", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "myBills", summary = "Final and cancelled bills on the record, newest first")
    List<Bill> bills(@PathVariable UUID patientId) { return app.bills(patient(), patientId); }

    @GetMapping(value = "/api/patient/records/{patientId}/bills/{billId}", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "myBill", summary = "A bill with its lines and payments")
    BillDetail bill(@PathVariable UUID patientId, @PathVariable UUID billId) { return app.bill(patient(), patientId, billId); }

    @PostMapping(value = "/api/patient/records/{patientId}/bills/{billId}/upi", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "payMyBillByUpi", summary = "Pay what is due on the bill by UPI; refused while another UPI payment waits on it")
    UpiPayment pay(@PathVariable UUID patientId, @PathVariable UUID billId) { return app.payUpi(patient(), patientId, billId); }

    @GetMapping(value = "/api/patient/records/{patientId}/access-log", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "whoOpenedMyRecord", summary = "Who at the hospital opened the record, with their role, the branch and when (last 12 months)")
    List<Access> accessLog(@PathVariable UUID patientId) { return app.accessLog(patient(), patientId); }

    @PostMapping(value = "/api/patient/account/deletion", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "askToDeleteMyLogin", summary = "Ask for this number's AmraCare login to be deleted (within 30 days); hospital records are kept by each hospital")
    LoginDeletions.Asked deleteLogin(@jakarta.validation.Valid @RequestBody(required = false) LoginDeletions.Ask in) { return deletions.ask(patient(), in); }

    private static ResponseEntity<byte[]> file(PatientApp.File f) {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(f.contentType() == null ? "application/octet-stream" : f.contentType()))
            .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + f.name().replaceAll("[^A-Za-z0-9._-]", "_") + "\"")
            .header(HttpHeaders.CACHE_CONTROL, "no-store").body(f.bytes());
    }
}
