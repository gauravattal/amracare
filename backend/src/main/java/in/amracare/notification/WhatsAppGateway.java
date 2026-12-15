package in.amracare.notification;

import in.amracare.shared.Lang;
import in.amracare.shared.IndianMobile;
import java.util.List;

/** Sends an approved WhatsApp template. Implementations: MetaWhatsAppGateway (Cloud API), FakeWhatsAppGateway. */
interface WhatsAppGateway {
    SendResult sendTemplate(IndianMobile to, String templateName, Lang lang, List<String> params);
}
