package in.amracare.notification;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Pretends to be Expo push (provider "fake", the default): logs and keeps what it was asked to send. A token that
 * contains "gone" answers like an uninstalled app (DeviceNotRegistered).
 */
@Component
@ConditionalOnProperty(name = "amracare.notifications.push.provider", havingValue = "fake", matchIfMissing = true)
public class FakePushGateway implements PushGateway {
    private static final Logger log = LoggerFactory.getLogger(FakePushGateway.class);
    public record Sent(String token, String phone, String title, String body, Map<String, String> data) {}

    private final List<Sent> sent = new CopyOnWriteArrayList<>();

    @Override
    public List<Result> send(List<Push> pushes) {
        List<Result> out = new ArrayList<>();
        for (Push p : pushes) {
            if (p.token().contains("gone")) { out.add(new Result.Gone("DeviceNotRegistered")); continue; }
            sent.add(new Sent(p.token(), p.phone(), p.title(), p.body(), Map.copyOf(p.data())));
            log.info("fake push to {}: {}", p.token(), p.title());
            out.add(new Result.Ok("fake-push-" + UUID.randomUUID()));
        }
        return out;
    }

    public List<Sent> sent() { return List.copyOf(sent); }
    public void clear() { sent.clear(); }
}
