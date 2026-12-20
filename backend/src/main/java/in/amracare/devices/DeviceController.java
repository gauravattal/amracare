package in.amracare.devices;

import in.amracare.api.Idempotent;
import in.amracare.devices.DeviceDtos.*;
import in.amracare.identity.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/** DEV-046 devices (handbook 9z). Devices checks the permissions; the device's credential travels in X-Device. */
@RestController
@Tag(name = "devices", description = "Registered devices, revoking them and wiping their data")
@RequestMapping(value = "/api/devices", produces = MediaType.APPLICATION_JSON_VALUE)
class DeviceController {
    private final Devices devices;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    DeviceController(Devices devices, CurrentUserProvider users, WorkingBranch branch) { this.devices = devices; this.users = users; this.branch = branch; }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    @GetMapping("/me")
    @Operation(operationId = "getThisDevice", summary = "This device's state from its X-Device credential (NONE without one); wipe means delete its data now")
    ThisDevice me(@RequestHeader(value = Devices.HEADER, required = false) String device) { return devices.me(user(), device); }

    @PostMapping("/me/wiped")
    @Idempotent
    @Operation(operationId = "reportDeviceWiped", summary = "A removed device reports that it deleted its AmraCare data")
    ThisDevice wiped(@RequestHeader(value = Devices.HEADER, required = false) String device) { return devices.wiped(user(), device); }

    @PostMapping(value = "/register", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "registerDevice", summary = "Register this device with a one-time code from the admin; the credential is shown once")
    Registered register(@Valid @RequestBody Register in) { return devices.register(user(), in); }

    @PostMapping(value = "/codes", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "createDeviceCode", summary = "A one-time code (10 minutes) to register a device at the working branch (DEVICE_MANAGE)")
    NewCode code(@Valid @RequestBody CodeRequest in) { CurrentUser u = user(); return devices.createCode(u, branch.current(u), in); }

    @GetMapping
    @Operation(operationId = "listDevices", summary = "The hospital's devices (DEVICE_MANAGE)")
    List<Device> list() { CurrentUser u = user(); return devices.list(u, branch.current(u)); }

    @PostMapping(value = "/{id}/revoke", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "revokeDevice", summary = "Remove a device: its next request is refused and its data is wiped at its next check-in")
    Device revoke(@PathVariable UUID id, @Valid @RequestBody Revoke in) { CurrentUser u = user(); return devices.revoke(u, branch.current(u), id, in); }

    @GetMapping("/settings")
    @Operation(operationId = "getDeviceSettings", summary = "Whether staff may use AmraCare only from registered devices")
    DeviceSettings settings() { CurrentUser u = user(); return devices.settings(u, branch.current(u)); }

    @PutMapping(value = "/settings", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "saveDeviceSettings", summary = "Require registered devices for staff, or not (DEVICE_MANAGE)")
    DeviceSettings saveSettings(@Valid @RequestBody DeviceSettings in) { CurrentUser u = user(); return devices.saveSettings(u, branch.current(u), in); }
}
