package in.amracare.homelog;

import in.amracare.homelog.HomeLogDtos.*;
import in.amracare.identity.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/** DEV-092: home BP and sugar, from the patient app and for the doctor. */
@RestController
class HomeLogController {
    private final HomeLog log;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;
    HomeLogController(HomeLog log, CurrentUserProvider users, WorkingBranch branch) { this.log = log; this.users = users; this.branch = branch; }

    private static PatientUser patient() {
        if (!(SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken jwt))
            throw new TokenClaims.InvalidToken("no signed-in patient");
        return PatientClaims.toPatient(jwt.getToken().getClaims());
    }

    @PostMapping(value = "/api/patient/records/{patientId}/home-readings", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Tag(name = "patient-home-log")
    @Operation(operationId = "addHomeReading", summary = "Log a BP or sugar reading taken at home")
    Reading add(@PathVariable UUID patientId, @Valid @RequestBody NewReading in) { return log.add(patient(), patientId, in); }

    @GetMapping(value = "/api/patient/records/{patientId}/home-readings", produces = MediaType.APPLICATION_JSON_VALUE)
    @Tag(name = "patient-home-log")
    @Operation(operationId = "myHomeReadings", summary = "Home readings of the last 90 days, newest first")
    List<Reading> mine(@PathVariable UUID patientId) { return log.mine(patient(), patientId); }

    @PostMapping(value = "/api/patient/records/{patientId}/home-readings/{readingId}/remove")
    @Tag(name = "patient-home-log")
    @Operation(operationId = "removeHomeReading", summary = "Take off a reading entered by mistake")
    void remove(@PathVariable UUID patientId, @PathVariable UUID readingId) { log.remove(patient(), patientId, readingId); }

    @GetMapping(value = "/api/patients/{patientId}/home-readings", produces = MediaType.APPLICATION_JSON_VALUE)
    @Tag(name = "clinical")
    @Operation(operationId = "homeReadingTrend", summary = "The patient's home BP and sugar for the consultation, with averages")
    Trend trend(@PathVariable UUID patientId, @RequestParam(defaultValue = "90") int days) {
        CurrentUser u = users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user"));
        return log.trend(u, branch.current(u), patientId, days);
    }
}
