package in.amracare.keycloak;

import org.keycloak.authentication.AuthenticationFlowContext;
import org.keycloak.authentication.AuthenticationFlowError;
import org.keycloak.authentication.Authenticator;
import org.keycloak.events.Errors;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserModel;

import java.util.List;

/**
 * Step "AmraCare phone number" (patient app): asks for a mobile number and finds the one account whose phone_number
 * is that number. Followed by the mobile OTP step, which proves the person holds the phone.
 * Several accounts on one number (a family sharing a phone) are refused for now; a profile picker comes with the
 * patient module (architecture edge case on shared phones).
 */
class PhoneIdentifierAuthenticator implements Authenticator {
    @Override
    public void authenticate(AuthenticationFlowContext ctx) {
        ctx.challenge(ctx.form().createForm("amracare-phone.ftl"));
    }

    @Override
    public void action(AuthenticationFlowContext ctx) {
        String typed = ctx.getHttpRequest().getDecodedFormParameters().getFirst("phone");
        var phone = IndianPhone.e164(typed);
        if (phone.isEmpty()) {
            ctx.failureChallenge(AuthenticationFlowError.INVALID_USER,
                ctx.form().setAttribute("phone", typed).setError("amracare.phone.invalid").createForm("amracare-phone.ftl"));
            return;
        }
        List<UserModel> users = ctx.getSession().users()
            .searchForUserByUserAttributeStream(ctx.getRealm(), MobileOtpAuthenticator.PHONE_ATTRIBUTE, phone.get())
            .filter(UserModel::isEnabled).limit(2).toList();
        if (users.size() != 1) {
            ctx.getEvent().error(Errors.USER_NOT_FOUND);
            ctx.failureChallenge(AuthenticationFlowError.UNKNOWN_USER, ctx.form().setAttribute("phone", typed)
                .setError(users.isEmpty() ? "amracare.phone.unknown" : "amracare.phone.shared").createForm("amracare-phone.ftl"));
            return;
        }
        ctx.setUser(users.get(0));
        ctx.success();
    }

    @Override public boolean requiresUser() { return false; }
    @Override public boolean configuredFor(KeycloakSession session, RealmModel realm, UserModel user) { return true; }
    @Override public void setRequiredActions(KeycloakSession session, RealmModel realm, UserModel user) {}
    @Override public void close() {}
}
