package in.amracare.notification;

import in.amracare.api.Idempotent;
import in.amracare.identity.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

/** DEV-026A: how patients without the AmraCare app get messages. SETTINGS_MANAGE (admin, owner). */
@RestController
@Tag(name = "settings", description = "Hospital settings")
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
class NotificationSettingsController {
    record SettingChange(@NotNull NotificationSettings.Fallback fallback) {}

    private final NotificationSettings settings;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    NotificationSettingsController(NotificationSettings settings, CurrentUserProvider users, WorkingBranch branch) {
        this.settings = settings; this.users = users; this.branch = branch;
    }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    @GetMapping("/api/settings/notifications")
    @Operation(operationId = "getNotificationSettings", summary = "What patients without the app receive: NONE, SMS or WHATSAPP_SMS")
    NotificationSettings.Setting get() {
        CurrentUser u = user();
        return settings.get(u, branch.current(u));
    }

    @PutMapping(value = "/api/settings/notifications", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "setNotificationSettings", summary = "Change what patients without the app receive")
    NotificationSettings.Setting set(@Valid @RequestBody SettingChange in) {
        CurrentUser u = user();
        return settings.set(u, branch.current(u), in.fallback());
    }
}
