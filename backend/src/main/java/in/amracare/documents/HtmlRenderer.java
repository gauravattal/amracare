package in.amracare.documents;

import in.amracare.shared.Lang;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Turns a template + data + labels into HTML. Thymeleaf escapes every th:text value, so a patient name like
 * "<script>" prints as text. Labels come from {name}_{lang}.properties (UTF-8); every language must have every key,
 * which DocumentsTest checks.
 */
@Component
class HtmlRenderer {
    private final TemplateEngine engine = new TemplateEngine();

    HtmlRenderer() {
        var resolver = new ClassLoaderTemplateResolver();
        resolver.setPrefix("documents/templates/");
        resolver.setSuffix(".html");
        resolver.setTemplateMode(TemplateMode.HTML);
        resolver.setCharacterEncoding("UTF-8");
        resolver.setCacheable(true);
        engine.setTemplateResolver(resolver);
    }

    String render(DocumentTemplate template, int version, Lang lang, Object data) {
        var ctx = new Context(Locale.forLanguageTag(lang.code()));
        ctx.setVariable("d", data);
        ctx.setVariable("t", labels(template, lang));
        ctx.setVariable("lang", lang.code());
        return engine.process(template.templateName + "/v" + version, ctx);
    }

    static Map<String, String> labels(DocumentTemplate template, Lang lang) {
        var file = "documents/labels/" + template.templateName + "_" + lang.code() + ".properties";
        try (var in = new InputStreamReader(new ClassPathResource(file).getInputStream(), StandardCharsets.UTF_8)) {
            var p = new Properties();
            p.load(in);
            var m = new TreeMap<String, String>();
            p.forEach((k, v) -> m.put((String) k, (String) v));
            return Collections.unmodifiableMap(m);
        } catch (IOException e) {
            throw new IllegalStateException("missing labels " + file, e);
        }
    }
}
