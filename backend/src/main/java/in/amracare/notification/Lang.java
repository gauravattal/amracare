package in.amracare.notification;

/** Message languages. The code is the same one WhatsApp uses for template languages. */
public enum Lang {
    EN, MR, HI;
    public String code() { return name().toLowerCase(); }
    public static Lang of(String code) { return valueOf(code.toUpperCase()); }
}
