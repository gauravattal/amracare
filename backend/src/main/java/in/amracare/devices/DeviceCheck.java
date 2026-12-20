package in.amracare.devices;

import in.amracare.identity.CurrentUserProvider;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * DEV-046: every staff API request passes the device check (Devices.check). Not checked: requests without a staff
 * user (patients, webhooks, public links), /api/me (the app needs it to start) and /api/devices/** (registering,
 * this device's state and wiping; managing devices needs DEVICE_MANAGE).
 */
@Configuration
class DeviceCheck implements WebMvcConfigurer, HandlerInterceptor {
    private final Devices devices;
    private final CurrentUserProvider users;

    DeviceCheck(Devices devices, CurrentUserProvider users) { this.devices = devices; this.users = users; }

    @Override public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/api/**").excludePathPatterns("/api/me", "/api/devices", "/api/devices/**");
    }

    @Override
    public boolean preHandle(HttpServletRequest req, HttpServletResponse res, Object handler) {
        in.amracare.identity.CurrentUser user;
        try { user = users.current().orElse(null); }
        catch (in.amracare.identity.TokenClaims.InvalidToken e) { return true; }   // not a staff login (a patient's app): not ours to check
        if (user != null) devices.check(user, req.getHeader(Devices.HEADER));
        return true;
    }
}
