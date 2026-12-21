package in.amracare.staff;

import in.amracare.shared.UserError;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Logins kept in memory: for tests and local runs without a Keycloak admin address (handbook 9ag). */
public class FakeStaffDirectory implements StaffDirectory {
    /** One login as the fake keeps it; tests read these. */
    public record Entry(String id, Login login, String password, boolean enabled) {}

    private final Map<String, Entry> byId = new ConcurrentHashMap<>();

    @Override public synchronized String create(Login login, String password) {
        if (usernameTaken(login.username())) throw new UserError("login-name-taken", "This login name is already used.");
        if (password != null) check(login.username(), password);
        String id = UUID.randomUUID().toString();
        byId.put(id, new Entry(id, login, password, password != null));
        return id;
    }
    @Override public void update(String userId, Login login) { byId.computeIfPresent(userId, (k, e) -> new Entry(k, login, e.password(), e.enabled())); }
    @Override public void setPassword(String userId, String password) {
        var e = byId.get(userId);
        if (e == null) throw new IllegalStateException("no login " + userId);
        check(e.login().username(), password);
        byId.put(userId, new Entry(userId, e.login(), password, e.enabled()));
    }
    @Override public void setEnabled(String userId, boolean enabled) { byId.computeIfPresent(userId, (k, e) -> new Entry(k, e.login(), e.password(), enabled)); }
    @Override public boolean usernameTaken(String username) { return byId.values().stream().anyMatch(e -> e.login().username().equals(username)); }

    public Optional<Entry> get(String userId) { return Optional.ofNullable(byId.get(userId)); }
    public Optional<Entry> byUsername(String username) { return byId.values().stream().filter(e -> e.login().username().equals(username)).findFirst(); }

    /** The same rules as the realm's password policy: length(10) and notUsername. */
    static void check(String username, String password) {
        if (password.length() < 10 || password.equalsIgnoreCase(username))
            throw new UserError("weak-password", "Use at least 10 characters, not the login name.");
    }
}
