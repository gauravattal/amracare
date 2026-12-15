package in.amracare.notification;

import in.amracare.shared.Lang;
import in.amracare.shared.IndianMobile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Pretends to be WhatsApp (provider "fake", the default): logs and keeps what it was asked to send.
 * Numbers added with notOnWhatsApp(...) answer like a number without WhatsApp, to exercise the SMS fallback.
 */
@Component
@ConditionalOnProperty(name = "amracare.notifications.whatsapp.provider", havingValue = "fake", matchIfMissing = true)
public class FakeWhatsAppGateway implements WhatsAppGateway {
    private static final Logger log = LoggerFactory.getLogger(FakeWhatsAppGateway.class);
    public record Sent(String providerId, String to, String template, String lang, List<String> params) {}

    private final List<Sent> sent = new CopyOnWriteArrayList<>();
    private final Set<String> notOnWhatsApp = ConcurrentHashMap.newKeySet();

    @Override
    public SendResult sendTemplate(IndianMobile to, String templateName, Lang lang, List<String> params) {
        if (notOnWhatsApp.contains(to.e164())) return new SendResult.NotDeliverable("not-on-whatsapp");
        String id = "fake-wa-" + UUID.randomUUID();
        sent.add(new Sent(id, to.e164(), templateName, lang.code(), List.copyOf(params)));
        log.info("fake WhatsApp to {}: {} [{}] {}", to.masked(), templateName, lang.code(), params);
        return new SendResult.Accepted(id);
    }

    public List<Sent> sent() { return List.copyOf(sent); }
    public void notOnWhatsApp(String e164) { notOnWhatsApp.add(e164); }
    public void clear() { sent.clear(); notOnWhatsApp.clear(); }
}
