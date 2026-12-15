package in.amracare.notification;

import in.amracare.shared.Lang;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.util.*;

/**
 * Loads resources/notifications/templates.json at startup and checks it: every template has en, mr and hi text
 * using the same parameters, and its WhatsApp parameters are among them. A broken file stops the app from starting.
 */
@Component
class TemplateCatalog {
    private final Map<String, Template> byCode;

    TemplateCatalog() { this(load("notifications/templates.json")); }

    TemplateCatalog(Map<String, Template> byCode) { this.byCode = Map.copyOf(byCode); }

    Optional<Template> find(String code) { return Optional.ofNullable(byCode.get(code)); }
    Collection<Template> all() { return byCode.values(); }

    static Map<String, Template> load(String resource) {
        try (InputStream in = new ClassPathResource(resource).getInputStream()) {
            JsonNode root = JsonMapper.builder().build().readTree(in);
            Map<String, Template> out = new TreeMap<>();
            for (JsonNode n : root.get("templates")) {
                Map<Lang, String> text = new EnumMap<>(Lang.class);
                for (Lang l : Lang.values()) {
                    JsonNode t = n.path("text").get(l.code());
                    if (t == null || t.asString().isBlank()) throw new IllegalStateException(n.get("code").asString() + " has no " + l.code() + " text");
                    text.put(l, t.asString());
                }
                List<String> waParams = new ArrayList<>();
                n.path("whatsappParams").forEach(p -> waParams.add(p.asString()));
                Template t = new Template(n.get("code").asString(), Category.valueOf(n.get("category").asString().toUpperCase()),
                    n.path("whatsappName").asString(null), List.copyOf(waParams), n.path("smsDltTemplateId").asString(null),
                    n.path("throttleGroup").asString(null), n.path("throttleMinutes").asInt(0), text);
                Set<String> en = t.variables(Lang.EN);
                for (Lang l : Lang.values())
                    if (!t.variables(l).equals(en)) throw new IllegalStateException(t.code() + ": " + l.code() + " uses " + t.variables(l) + ", en uses " + en);
                if (!en.containsAll(waParams)) throw new IllegalStateException(t.code() + ": WhatsApp params " + waParams + " not all in " + en);
                if (out.put(t.code(), t) != null) throw new IllegalStateException("duplicate template " + t.code());
            }
            return out;
        } catch (IOException e) {
            throw new IllegalStateException("cannot read " + resource, e);
        }
    }
}
