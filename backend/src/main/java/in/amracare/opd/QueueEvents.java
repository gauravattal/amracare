package in.amracare.opd;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * DEV-027 live queue updates (server-sent events). Screens subscribe per session; after a queue change commits, every
 * subscriber gets {@code event: queue, data: {"version": n}} and reloads GET /api/queue. Events carry no patient data.
 * A comment line every 20 s keeps proxies from closing idle streams; a stream ends after 10 minutes and the screen
 * reconnects. Subscribers live in this server's memory only: with more than one app server, changes made on another
 * server arrive through the screen's 30-second reload instead (handbook 16.3).
 */
@Component
class QueueEvents {
    private static final Logger log = LoggerFactory.getLogger(QueueEvents.class);
    static final long TIMEOUT_MS = 10 * 60_000L;
    private final Map<String, Set<SseEmitter>> subscribers = new ConcurrentHashMap<>();

    private static String id(UUID tenantId, String sessionKey) { return tenantId + "|" + sessionKey; }

    SseEmitter subscribe(UUID tenantId, String sessionKey, int version) {
        SseEmitter emitter = new SseEmitter(TIMEOUT_MS);
        String id = id(tenantId, sessionKey);
        subscribers.computeIfAbsent(id, k -> ConcurrentHashMap.newKeySet()).add(emitter);
        Runnable drop = () -> remove(id, emitter);
        emitter.onCompletion(drop);
        emitter.onTimeout(drop);
        emitter.onError(e -> drop.run());
        send(id, emitter, version);
        return emitter;
    }

    /** After the current transaction commits (or now, outside one): tell every screen on this session. */
    void changed(UUID tenantId, String sessionKey, int version) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { publish(tenantId, sessionKey, version); }
            });
        } else publish(tenantId, sessionKey, version);
    }

    void publish(UUID tenantId, String sessionKey, int version) {
        String id = id(tenantId, sessionKey);
        for (SseEmitter e : subscribers.getOrDefault(id, Set.of())) send(id, e, version);
    }

    @Scheduled(fixedDelay = 20_000)
    void heartbeat() {
        subscribers.forEach((id, set) -> set.forEach(e -> {
            try { e.send(SseEmitter.event().comment("ping")); }
            catch (IOException | IllegalStateException ex) { remove(id, e); }
        }));
    }

    int subscriberCount(UUID tenantId, String sessionKey) {
        return subscribers.getOrDefault(id(tenantId, sessionKey), Set.of()).size();
    }

    private void send(String id, SseEmitter e, int version) {
        try {
            e.send(SseEmitter.event().name("queue").data("{\"version\":" + version + "}", MediaType.APPLICATION_JSON));
        } catch (IOException | IllegalStateException ex) {
            log.debug("queue stream closed: {}", ex.toString());
            remove(id, e);
        }
    }

    private void remove(String id, SseEmitter e) {
        subscribers.computeIfPresent(id, (k, set) -> { set.remove(e); return set.isEmpty() ? null : set; });
    }
}
