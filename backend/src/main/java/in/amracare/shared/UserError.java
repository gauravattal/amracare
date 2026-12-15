package in.amracare.shared;

/**
 * A request that breaks a business rule the user can fix (for example "the bill series is not set up").
 * The web layer turns it into HTTP 422 with an RFC 9457 body whose "code" is this error's code
 * and whose detail is the message, so write the message in plain words for hospital staff.
 */
public class UserError extends RuntimeException {
    private final String code;

    public UserError(String code, String message) {
        super(message);
        if (code == null || !code.matches("[a-z0-9-]{1,64}")) throw new IllegalArgumentException("bad error code: " + code);
        this.code = code;
    }

    public String code() { return code; }
}
