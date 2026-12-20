package in.amracare.shared;

/**
 * A request refused for who or where it comes from rather than for a rule the user can fix (DEV-046: a revoked or
 * unregistered device). The web layer turns it into HTTP 403 with this code.
 */
public class Refused extends RuntimeException {
    private final String code;

    public Refused(String code, String message) {
        super(message);
        if (code == null || !code.matches("[a-z0-9-]{1,64}")) throw new IllegalArgumentException("bad error code: " + code);
        this.code = code;
    }

    public String code() { return code; }
}
