package in.amracare.keycloak;

import java.util.Optional;

/** Same rules as the backend's shared.IndianMobile (kept separate: this jar runs inside Keycloak). */
final class IndianPhone {
    private IndianPhone() {}

    static Optional<String> e164(String typed) {
        if (typed == null) return Optional.empty();
        String d = typed.replaceAll("[\\s().-]", "");
        if (d.startsWith("+91")) d = d.substring(3);
        else if (d.length() == 12 && d.startsWith("91")) d = d.substring(2);
        else if (d.length() == 11 && d.startsWith("0")) d = d.substring(1);
        return d.matches("[6-9]\\d{9}") ? Optional.of("+91" + d) : Optional.empty();
    }

    /** "+91 98xxxxx112" for the screen. */
    static String masked(String e164) { return "+91 " + e164.substring(3, 5) + "xxxxx" + e164.substring(10); }
}
