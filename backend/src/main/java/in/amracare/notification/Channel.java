package in.amracare.notification;

/** WhatsApp is tried first; SMS is the fallback (EC-63). */
enum Channel {
    WHATSAPP, SMS;
    String code() { return name().toLowerCase(); }
}
