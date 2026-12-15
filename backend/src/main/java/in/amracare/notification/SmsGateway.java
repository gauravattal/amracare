package in.amracare.notification;

import in.amracare.shared.IndianMobile;

/**
 * Sends a DLT-registered SMS (TRAI rules: registered sender id, template id and entity id; the text must match the
 * registered template). Marathi and Hindi go as Unicode SMS. Implementation today: FakeSmsGateway; the Indian SMS
 * provider is not chosen yet.
 */
interface SmsGateway {
    SendResult send(IndianMobile to, String text, String dltTemplateId, boolean unicode);
}
