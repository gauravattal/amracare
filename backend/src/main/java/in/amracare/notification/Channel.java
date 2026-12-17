package in.amracare.notification;

/** APP (free) first when the patient has the app (DEV-026A); then, as the hospital chooses, WhatsApp and SMS (EC-63). */
enum Channel {
    WHATSAPP, SMS, APP;
    String code() { return name().toLowerCase(); }
}
