package in.amracare.messaging;

import in.amracare.audit.AuditLog;
import in.amracare.identity.Access;
import in.amracare.identity.CurrentUserProvider;
import in.amracare.identity.Permission;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * Platform operations only (permission OPS_MANAGE, role platform-ops): dead letters are shared by all hospitals.
 *   GET  /api/ops/dead-letters                      → {"pharmacy-stock": 2, ...}
 *   POST /api/ops/dead-letters/{consumer}/replay?max=100 → {"replayed": 2}
 */
@RestController
@RequestMapping("/api/ops/dead-letters")
class DeadLetterController {
    private final DeadLetters deadLetters;
    private final CurrentUserProvider users;
    private final AuditLog audit;

    DeadLetterController(DeadLetters deadLetters, CurrentUserProvider users, AuditLog audit) {
        this.deadLetters = deadLetters; this.users = users; this.audit = audit;
    }

    @GetMapping
    Map<String, Long> counts() {
        Access.requirePlatform(users.current().orElse(null), Permission.OPS_MANAGE);
        return deadLetters.counts();
    }

    @PostMapping("/{consumer}/replay")
    @Transactional
    Map<String, Integer> replay(@PathVariable String consumer, @RequestParam(defaultValue = "100") int max) {
        Access.requirePlatform(users.current().orElse(null), Permission.OPS_MANAGE);
        int n = deadLetters.replay(consumer, Math.max(1, Math.min(max, 1000)));
        audit.record("dead-letters.replayed", "queue", null, null, Map.of("consumer", consumer, "count", n));
        return Map.of("replayed", n);
    }
}
