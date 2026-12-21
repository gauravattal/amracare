package in.amracare.staff;

import in.amracare.shared.UserError;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.time.Instant;
import java.util.*;

/**
 * Staff logins through Keycloak's admin REST API, signed in as the service account of client amracare-backend
 * (client credentials; its only roles: manage, view and query users, view the realm; handbook 9ag).
 */
class KeycloakStaffDirectory implements StaffDirectory {
    private final RestClient http;
    private final StaffProperties.Keycloak kc;
    private String token;
    private Instant tokenUntil = Instant.EPOCH;

    KeycloakStaffDirectory(RestClient.Builder builder, StaffProperties.Keycloak kc) {
        this.http = builder.clone().baseUrl(kc.url().replaceAll("/$", "")).build();
        this.kc = kc;
    }

    private synchronized String token() {
        if (Instant.now().isBefore(tokenUntil)) return token;
        var form = new LinkedMultiValueMap<String, String>();
        form.add("grant_type", "client_credentials");
        form.add("client_id", kc.clientId());
        form.add("client_secret", kc.clientSecret());
        Map<?, ?> t = http.post().uri("/realms/{r}/protocol/openid-connect/token", kc.realm())
            .contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form).retrieve().body(Map.class);
        token = (String) Objects.requireNonNull(t).get("access_token");
        long seconds = t.get("expires_in") instanceof Number n ? n.longValue() : 60;
        tokenUntil = Instant.now().plusSeconds(Math.max(10, seconds - 30));
        return token;
    }

    private Map<String, Object> representation(Login l) {
        var u = new LinkedHashMap<String, Object>();
        u.put("username", l.username());
        String name = l.fullName().strip();
        int space = name.lastIndexOf(' ');
        u.put("firstName", space > 0 ? name.substring(0, space) : name);
        u.put("lastName", space > 0 ? name.substring(space + 1) : "");
        u.put("attributes", Map.of(
            "tenant_id", List.of(l.tenantId().toString()),
            "facility_ids", l.branches().stream().map(UUID::toString).sorted().toList(),
            "phone_number", List.of(l.phone())));
        return u;
    }

    @Override public String create(Login login, String password) {
        var u = representation(login);
        u.put("enabled", password != null);
        if (password != null) u.put("credentials", List.of(Map.of("type", "password", "value", password, "temporary", false)));
        try {
            var created = http.post().uri("/admin/realms/{r}/users", kc.realm()).header("Authorization", "Bearer " + token())
                .contentType(MediaType.APPLICATION_JSON).body(u).retrieve().toBodilessEntity();
            String path = Objects.requireNonNull(created.getHeaders().getLocation(), "no Location for new user").getPath();
            String id = path.substring(path.lastIndexOf('/') + 1);
            setRoles(id, login.roles());
            return id;
        } catch (HttpClientErrorException e) {
            throw refusal(e);
        }
    }

    @Override public void update(String userId, Login login) {
        try {
            http.put().uri("/admin/realms/{r}/users/{id}", kc.realm(), userId).header("Authorization", "Bearer " + token())
                .contentType(MediaType.APPLICATION_JSON).body(representation(login)).retrieve().toBodilessEntity();
            setRoles(userId, login.roles());
        } catch (HttpClientErrorException e) {
            throw refusal(e);
        }
    }

    /** Leaves non-staff roles (default roles, offline access) alone; adds and removes only staff roles. */
    private void setRoles(String userId, Set<String> wanted) {
        List<Map<String, Object>> current = http.get().uri("/admin/realms/{r}/users/{id}/role-mappings/realm", kc.realm(), userId)
            .header("Authorization", "Bearer " + token()).retrieve().body(new org.springframework.core.ParameterizedTypeReference<>() {});
        var remove = Objects.requireNonNull(current).stream()
            .filter(r -> STAFF_ROLES.contains((String) r.get("name")) && !wanted.contains((String) r.get("name"))).toList();
        var have = current.stream().map(r -> (String) r.get("name")).collect(java.util.stream.Collectors.toSet());
        var add = new ArrayList<Map<?, ?>>();
        for (String role : wanted) {
            if (have.contains(role)) continue;
            add.add(http.get().uri("/admin/realms/{r}/roles/{role}", kc.realm(), role).header("Authorization", "Bearer " + token())
                .retrieve().body(Map.class));
        }
        if (!remove.isEmpty())
            http.method(org.springframework.http.HttpMethod.DELETE).uri("/admin/realms/{r}/users/{id}/role-mappings/realm", kc.realm(), userId)
                .header("Authorization", "Bearer " + token()).contentType(MediaType.APPLICATION_JSON).body(remove).retrieve().toBodilessEntity();
        if (!add.isEmpty())
            http.post().uri("/admin/realms/{r}/users/{id}/role-mappings/realm", kc.realm(), userId)
                .header("Authorization", "Bearer " + token()).contentType(MediaType.APPLICATION_JSON).body(add).retrieve().toBodilessEntity();
    }

    @Override public void setPassword(String userId, String password) {
        try {
            http.put().uri("/admin/realms/{r}/users/{id}/reset-password", kc.realm(), userId).header("Authorization", "Bearer " + token())
                .contentType(MediaType.APPLICATION_JSON).body(Map.of("type", "password", "value", password, "temporary", false))
                .retrieve().toBodilessEntity();
        } catch (HttpClientErrorException e) {
            throw refusal(e);
        }
    }

    @Override public void setEnabled(String userId, boolean enabled) {
        http.put().uri("/admin/realms/{r}/users/{id}", kc.realm(), userId).header("Authorization", "Bearer " + token())
            .contentType(MediaType.APPLICATION_JSON).body(Map.of("enabled", enabled)).retrieve().toBodilessEntity();
        if (!enabled)
            http.post().uri("/admin/realms/{r}/users/{id}/logout", kc.realm(), userId).header("Authorization", "Bearer " + token())
                .retrieve().toBodilessEntity();
    }

    @Override public boolean usernameTaken(String username) {
        List<?> found = http.get().uri("/admin/realms/{r}/users?username={u}&exact=true", kc.realm(), username)
            .header("Authorization", "Bearer " + token()).retrieve().body(List.class);
        return found != null && !found.isEmpty();
    }

    /** Keycloak's refusals in the app's words: a taken name (409) or a password the realm's policy rejects (400). */
    static RuntimeException refusal(HttpClientErrorException e) {
        HttpStatusCode s = e.getStatusCode();
        if (s.value() == 409) return new UserError("login-name-taken", "This login name is already used.");
        String body = e.getResponseBodyAsString();
        if (s.value() == 400 && body.toLowerCase(Locale.ROOT).contains("password"))
            return new UserError("weak-password", "Use at least 10 characters, not the login name, and not one of your last 3 passwords.");
        return e;
    }
}
