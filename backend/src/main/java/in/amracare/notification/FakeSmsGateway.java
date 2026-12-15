package in.amracare.notification;

import in.amracare.shared.IndianMobile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/** Pretends to be the DLT SMS provider (provider "fake", the default): logs and keeps what it was asked to send. */
@Component
@ConditionalOnProperty(name = "amracare.notifications.sms.provider", havingValue = "fake", matchIfMissing = true)
public class FakeSmsGateway implements SmsGateway {
    private static final Logger log = LoggerFactory.getLogger(FakeSmsGateway.class);
    public record Sent(String providerId, String to, String text, String dltTemplateId, boolean unicode) {}

    private final List<Sent> sent = new CopyOnWriteArrayList<>();

    @Override
    public SendResult send(IndianMobile to, String text, String dltTemplateId, boolean unicode) {
        String id = "fake-sms-" + UUID.randomUUID();
        sent.add(new Sent(id, to.e164(), text, dltTemplateId, unicode));
        log.info("fake SMS to {} (DLT {}): {}", to.masked(), dltTemplateId, text);
        return new SendResult.Accepted(id);
    }

    public List<Sent> sent() { return List.copyOf(sent); }
    public void clear() { sent.clear(); }
}
