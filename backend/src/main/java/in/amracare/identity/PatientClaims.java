package in.amracare.identity;

import in.amracare.shared.IndianMobile;

import java.util.*;

/**
 * Turns access-token claims into a PatientUser. Fails closed like TokenClaims: the token must come from the patient
 * app (azp = amracare-patient), carry the realm role "patient" and a valid Indian mobile number.
 * A staff token is never a patient token, and a patient token is never a staff token (TokenClaims refuses it).
 */
public final class PatientClaims {
    public static final String CLIENT = "amracare-patient";
    public static final String ROLE = "patient";
    private PatientClaims() {}

    public static PatientUser toPatient(Map<String, Object> claims) {
        String sub = claims.get("sub") instanceof String s && !s.isBlank() ? s : null;
        if (sub == null) throw refuse("no subject");
        if (!CLIENT.equals(claims.get("azp"))) throw refuse("not a patient-app token");
        boolean patient = claims.get("realm_access") instanceof Map<?, ?> ra && ra.get("roles") instanceof Collection<?> roles
            && roles.contains(ROLE);
        if (!patient) throw refuse("no patient role");
        String phone = claims.get("phone_number") instanceof String p ? IndianMobile.parse(p).map(IndianMobile::e164).orElse(null) : null;
        if (phone == null) throw refuse("no valid phone_number");
        String name = claims.get("name") instanceof String n && !n.isBlank() ? n.strip() : null;
        return new PatientUser(sub, phone, name);
    }

    private static TokenClaims.InvalidToken refuse(String why) { return new TokenClaims.InvalidToken("patient token refused: " + why); }
}
