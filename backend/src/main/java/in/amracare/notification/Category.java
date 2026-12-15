package in.amracare.notification;

/**
 * Why a message is sent, which decides whether a STOP reply blocks it (EC-64).
 *   OTP       login and consent codes; always sent
 *   REQUIRED  messages the hospital must send by law (e.g. a personal-data breach notice); always sent
 *   SERVICE   token, turn and receipt messages; blocked by STOP on that channel
 *   MARKETING health camps and offers; blocked by STOP on any channel (and need the patient's consent)
 */
public enum Category {
    OTP, REQUIRED, SERVICE, MARKETING;
    public boolean blockedByOptOut() { return this == SERVICE || this == MARKETING; }
    public String code() { return name().toLowerCase(); }
}
