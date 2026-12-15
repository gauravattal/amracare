package in.amracare.keycloak;

import jakarta.ws.rs.core.MultivaluedMap;
import jakarta.ws.rs.core.Response;
import org.keycloak.authentication.AuthenticationFlowContext;
import org.keycloak.authentication.AuthenticationFlowError;
import org.keycloak.authentication.Authenticator;
import org.keycloak.events.Errors;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserModel;

import java.time.Clock;
import java.time.Instant;

/**
 * Step "AmraCare mobile OTP": sends a 6-digit code to the user's phone_number attribute through the AmraCare backend
 * (WhatsApp, else SMS) and asks for it. Comes after the user is known: after username and password for staff, after
 * the phone-number step for patients. Form: amracare-otp.ftl; texts: amracare.otp.* in messages_{en,mr,hi}.
 */
class MobileOtpAuthenticator implements Authenticator {
    static final String NOTE = "amracare.otp";
    static final String PHONE_ATTRIBUTE = "phone_number";
    private final BackendClient backend;
    private final Clock clock;

    MobileOtpAuthenticator(BackendClient backend, Clock clock) { this.backend = backend; this.clock = clock; }

    @Override
    public void authenticate(AuthenticationFlowContext ctx) {
        String phone = phoneOf(ctx.getUser());
        if (phone == null) {
            ctx.getEvent().user(ctx.getUser()).error(Errors.INVALID_USER);
            ctx.failureChallenge(AuthenticationFlowError.INVALID_USER,
                ctx.form().setError("amracare.otp.noPhone").createErrorPage(Response.Status.BAD_REQUEST));
            return;
        }
        sendNewCode(ctx, phone, 0, null);
    }

    @Override
    public void action(AuthenticationFlowContext ctx) {
        MultivaluedMap<String, String> form = ctx.getHttpRequest().getDecodedFormParameters();
        String phone = phoneOf(ctx.getUser());
        OtpChallenge ch = OtpChallenge.fromNote(ctx.getAuthenticationSession().getAuthNote(NOTE));
        if (phone == null || ch == null) { authenticate(ctx); return; }
        Instant now = clock.instant();

        if (form.containsKey("resend")) {
            if (ch.canResend(now)) sendNewCode(ctx, phone, ch.sends(), "amracare.otp.resent");
            else ctx.challenge(page(ctx, phone, ch).setError("amracare.otp.waitBeforeResend").createForm("amracare-otp.ftl"));
            return;
        }

        switch (ch.check(form.getFirst("otp"), now)) {
            case OK -> {
                ctx.getAuthenticationSession().removeAuthNote(NOTE);
                ctx.success();
            }
            case EXPIRED -> ctx.failureChallenge(AuthenticationFlowError.EXPIRED_CODE,
                page(ctx, phone, ch).setError("amracare.otp.expired").createForm("amracare-otp.ftl"));
            case LOCKED -> locked(ctx, phone, ch);
            case WRONG -> {
                OtpChallenge next = ch.withFailedAttempt();
                ctx.getAuthenticationSession().setAuthNote(NOTE, next.toNote());
                ctx.getEvent().user(ctx.getUser()).error(Errors.INVALID_USER_CREDENTIALS);
                if (next.attemptsLeft() == 0) { locked(ctx, phone, next); return; }
                ctx.failureChallenge(AuthenticationFlowError.INVALID_CREDENTIALS,
                    page(ctx, phone, next).setError("amracare.otp.wrong", next.attemptsLeft()).createForm("amracare-otp.ftl"));
            }
        }
    }

    private void locked(AuthenticationFlowContext ctx, String phone, OtpChallenge ch) {
        ctx.failureChallenge(AuthenticationFlowError.INVALID_CREDENTIALS,
            ctx.form().setError("amracare.otp.locked").createErrorPage(Response.Status.UNAUTHORIZED));
    }

    private void sendNewCode(AuthenticationFlowContext ctx, String phone, int sendsSoFar, String info) {
        var issued = OtpChallenge.issue(clock.instant(), sendsSoFar);
        UserModel user = ctx.getUser();
        String lang = language(ctx, user);
        BackendClient.Result r = backend.send(phone, issued.getKey(), lang, user.getFirstAttribute("tenant_id"));
        if (r != BackendClient.Result.SENT) {
            ctx.failureChallenge(AuthenticationFlowError.INTERNAL_ERROR,
                ctx.form().setError(r == BackendClient.Result.TOO_MANY ? "amracare.otp.tooMany" : "amracare.otp.sendFailed")
                    .createErrorPage(Response.Status.SERVICE_UNAVAILABLE));
            return;
        }
        ctx.getAuthenticationSession().setAuthNote(NOTE, issued.getValue().toNote());
        var f = page(ctx, phone, issued.getValue());
        if (info != null) f.setInfo(info);
        ctx.challenge(f.createForm("amracare-otp.ftl"));
    }

    private org.keycloak.forms.login.LoginFormsProvider page(AuthenticationFlowContext ctx, String phone, OtpChallenge ch) {
        return ctx.form().setAttribute("maskedPhone", IndianPhone.masked(phone)).setAttribute("attemptsLeft", ch.attemptsLeft());
    }

    static String phoneOf(UserModel user) {
        if (user == null) return null;
        return IndianPhone.e164(user.getFirstAttribute(PHONE_ATTRIBUTE)).orElse(null);
    }

    static String language(AuthenticationFlowContext ctx, UserModel user) {
        String l = ctx.getSession().getContext().resolveLocale(user).getLanguage();
        return l.equals("mr") || l.equals("hi") ? l : "en";
    }

    @Override public boolean requiresUser() { return true; }
    @Override public boolean configuredFor(KeycloakSession session, RealmModel realm, UserModel user) { return true; }
    @Override public void setRequiredActions(KeycloakSession session, RealmModel realm, UserModel user) {}
    @Override public void close() {}
}
