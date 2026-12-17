package in.amracare.notification;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * DEV-017, CI test environment only (amracare.test-endpoints.enabled, profile ci): what the fake WhatsApp and SMS
 * gateways were asked to send to one number, newest first, so end-to-end tests can read the login code.
 * Needs the internal secret; never exists in production (no profile there sets the property, and the fake
 * gateways it reads from do not exist when real providers are configured).
 */
@RestController
@ConditionalOnProperty(name = "amracare.test-endpoints.enabled", havingValue = "true")
class TestMessagesController {
    record Message(String channel, String to, String template, List<String> params, String text) {}

    private final ObjectProvider<FakeWhatsAppGateway> whatsapp;
    private final ObjectProvider<FakeSmsGateway> sms;
    private final ObjectProvider<FakePushGateway> push;
    private final byte[] secret;

    TestMessagesController(ObjectProvider<FakeWhatsAppGateway> whatsapp, ObjectProvider<FakeSmsGateway> sms, ObjectProvider<FakePushGateway> push,
                           @Value("${amracare.internal-secret:}") String secret) {
        this.whatsapp = whatsapp;
        this.sms = sms;
        this.push = push;
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
    }

    @GetMapping(value = "/api/test/messages", produces = MediaType.APPLICATION_JSON_VALUE)
    List<Message> messages(@RequestParam String to, @RequestHeader(value = "X-Internal-Secret", required = false) String given) {
        if (secret.length == 0 || given == null || !MessageDigest.isEqual(secret, given.getBytes(StandardCharsets.UTF_8)))
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        List<Message> out = new ArrayList<>();
        whatsapp.ifAvailable(w -> w.sent().stream().filter(s -> s.to().equals(to))
            .forEach(s -> out.add(new Message("whatsapp", s.to(), s.template(), s.params(), null))));
        sms.ifAvailable(g -> g.sent().stream().filter(s -> s.to().equals(to))
            .forEach(s -> out.add(new Message("sms", s.to(), null, List.of(), s.text()))));
        push.ifAvailable(g -> g.sent().stream().filter(s -> s.phone().equals(to))     // DEV-026A phone notifications
            .forEach(s -> out.add(new Message("push", s.phone(), null, List.of(), s.title() + ": " + s.body()))));
        Collections.reverse(out);
        return out;
    }
}
