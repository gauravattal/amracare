package in.amracare.shared;

/** Patient languages for messages and documents. code() is the ISO 639-1 code, which WhatsApp also uses. */
public enum Lang {
    EN, MR, HI;
    public String code() { return name().toLowerCase(); }
    public static Lang of(String code) { return valueOf(code.toUpperCase()); }
}
