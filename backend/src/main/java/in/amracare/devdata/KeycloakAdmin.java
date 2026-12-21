package in.amracare.devdata;

import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;

import java.util.*;

/** The few Keycloak admin calls the seed needs: find or create a user, set a password, give a realm role. */
class KeycloakAdmin {
    private final RestClient http;
    private final String realm;
    private final String token;

    KeycloakAdmin(RestClient.Builder builder, SeedProperties.Keycloak kc, String realm) {
        this.http = builder.clone().baseUrl(kc.url().replaceAll("/$", "")).build();
        this.realm = realm;
        var form = new LinkedMultiValueMap<String, String>();
        form.add("grant_type", "password");
        form.add("client_id", "admin-cli");
        form.add("username", kc.adminUser());
        form.add("password", kc.adminPassword());
        Map<?, ?> t = http.post().uri("/realms/master/protocol/openid-connect/token")
            .contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form).retrieve().body(Map.class);
        this.token = (String) Objects.requireNonNull(t).get("access_token");
    }

    /** The id of an existing user, if any (DEV-021: the seed records demo staff in staff_member). */
    Optional<String> userId(String username) {
        List<?> found = http.get().uri("/admin/realms/{r}/users?username={u}&exact=true", realm, username)
            .header("Authorization", "Bearer " + token).retrieve().body(List.class);
        return found == null || found.isEmpty() ? Optional.empty() : Optional.of((String) ((Map<?, ?>) found.get(0)).get("id"));
    }

    /** Creates the user if it does not exist (nothing is changed on an existing one). Returns true if created. */
    boolean ensureUser(String username, String firstName, String lastName, Map<String, List<String>> attributes,
                       String password, String role) {
        if (userId(username).isPresent()) return false;
        var user = new LinkedHashMap<String, Object>();
        user.put("username", username);
        user.put("enabled", true);
        user.put("firstName", firstName);
        user.put("lastName", lastName);
        user.put("attributes", attributes);
        if (password != null) user.put("credentials", List.of(Map.of("type", "password", "value", password, "temporary", false)));
        var created = http.post().uri("/admin/realms/{r}/users", realm).header("Authorization", "Bearer " + token)
            .contentType(MediaType.APPLICATION_JSON).body(user).retrieve().toBodilessEntity();
        String location = Objects.requireNonNull(created.getHeaders().getLocation(), "no Location for new user").getPath();
        String id = location.substring(location.lastIndexOf('/') + 1);
        Map<?, ?> roleRep = http.get().uri("/admin/realms/{r}/roles/{role}", realm, role)
            .header("Authorization", "Bearer " + token).retrieve().body(Map.class);
        http.post().uri("/admin/realms/{r}/users/{id}/role-mappings/realm", realm, id)
            .header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON)
            .body(List.of(roleRep)).retrieve().toBodilessEntity();
        return true;
    }
}
