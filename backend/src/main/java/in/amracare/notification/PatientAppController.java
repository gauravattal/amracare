package in.amracare.notification;

import in.amracare.identity.PatientClaims;
import in.amracare.identity.PatientUser;
import in.amracare.identity.TokenClaims;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

/**
 * DEV-026A patient-app endpoints: register the phone for notifications, sign it out, and the Messages screen.
 * Only patient-app tokens are accepted (PatientClaims); the number always comes from the token.
 */
@RestController
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
class PatientAppController {
    record DeviceRequest(@NotBlank @Size(max = 250) String pushToken, @NotBlank @Size(max = 10) String platform) {}
    record DeviceSignOut(@NotBlank @Size(max = 250) String pushToken) {}
    record ReadResult(int marked) {}

    private final PatientDevices devices;
    private final AppInbox inbox;

    PatientAppController(PatientDevices devices, AppInbox inbox) { this.devices = devices; this.inbox = inbox; }

    private static PatientUser patient() {
        if (!(SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken jwt))
            throw new TokenClaims.InvalidToken("no signed-in patient");
        return PatientClaims.toPatient(jwt.getToken().getClaims());
    }

    @PostMapping(value = "/api/patient/devices", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId = "registerPatientDevice", summary = "Send this phone's notifications here (Expo push token); repeating it is harmless")
    void register(@Valid @RequestBody DeviceRequest in) { devices.register(patient(), in.pushToken(), in.platform()); }

    @PostMapping(value = "/api/patient/devices/unregister", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId = "unregisterPatientDevice", summary = "Stop notifications to this phone (sign-out)")
    void unregister(@Valid @RequestBody DeviceSignOut in) { devices.unregister(patient(), in.pushToken()); }

    @GetMapping("/api/patient/messages")
    @Operation(operationId = "getPatientMessages", summary = "Messages from hospitals to the signed-in number, newest first, and how many are unread")
    AppInbox.Inbox messages(@RequestParam(defaultValue = "100") int limit) { return inbox.list(patient(), limit); }

    @PostMapping("/api/patient/messages/{id}/read")
    @Operation(operationId = "markPatientMessageRead", summary = "Mark one message read")
    ReadResult read(@PathVariable UUID id) {
        int n = inbox.markRead(patient(), id);
        if (n == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return new ReadResult(n);
    }

    @PostMapping("/api/patient/messages/read-all")
    @Operation(operationId = "markAllPatientMessagesRead", summary = "Mark every message read")
    ReadResult readAll() { return new ReadResult(inbox.markRead(patient(), null)); }
}
