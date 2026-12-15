package in.amracare.notification;

import in.amracare.shared.Lang;
import java.util.Map;
import java.util.UUID;

/**
 * What another module asks to send.
 *   phone     as typed (normalised by IndianMobile); a bad number is refused with UserError("bad-phone")
 *   lang      the patient's preferred language
 *   params    the template's parameters, all of them, nothing extra
 *   dedupKey  optional; the same key for the same hospital returns the first message instead of sending again,
 *             e.g. "token-issued:" + visitId
 *   patientId optional, for the patient's message history
 */
public record NotificationRequest(UUID tenantId, UUID patientId, String phone, Lang lang, String templateCode,
                                  Map<String, String> params, String dedupKey) {
    public NotificationRequest {
        params = params == null ? Map.of() : Map.copyOf(params);
    }
}
