package in.amracare.keycloak;

import org.keycloak.Config;
import org.keycloak.authentication.Authenticator;
import org.keycloak.authentication.AuthenticatorFactory;
import org.keycloak.models.AuthenticationExecutionModel;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakSessionFactory;
import org.keycloak.provider.ProviderConfigProperty;

import java.time.Clock;
import java.util.List;

public class MobileOtpAuthenticatorFactory implements AuthenticatorFactory {
    public static final String ID = "amracare-mobile-otp";
    private BackendClient backend;

    @Override public String getId() { return ID; }
    @Override public String getDisplayType() { return "AmraCare mobile OTP"; }
    @Override public String getHelpText() { return "Sends a 6-digit code to the user's phone_number by WhatsApp or SMS through the AmraCare backend."; }
    @Override public String getReferenceCategory() { return "otp"; }
    @Override public boolean isConfigurable() { return false; }
    @Override public boolean isUserSetupAllowed() { return false; }
    @Override public AuthenticationExecutionModel.Requirement[] getRequirementChoices() {
        return new AuthenticationExecutionModel.Requirement[]{AuthenticationExecutionModel.Requirement.REQUIRED,
            AuthenticationExecutionModel.Requirement.ALTERNATIVE, AuthenticationExecutionModel.Requirement.DISABLED};
    }
    @Override public List<ProviderConfigProperty> getConfigProperties() { return List.of(); }
    @Override public Authenticator create(KeycloakSession session) { return new MobileOtpAuthenticator(backend, Clock.systemUTC()); }
    @Override public void init(Config.Scope config) { backend = BackendClient.fromEnvironment(); }
    @Override public void postInit(KeycloakSessionFactory factory) {}
    @Override public void close() {}
}
