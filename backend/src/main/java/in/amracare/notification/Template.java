package in.amracare.notification;

import in.amracare.shared.Lang;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** One message template from resources/notifications/templates.json. */
record Template(String code, Category category, String whatsappName, List<String> whatsappParams,
                String smsDltTemplateId, String throttleGroup, int throttleMinutes, Map<Lang, String> text) {
    static final Pattern VAR = Pattern.compile("\\{\\{([a-z][a-zA-Z0-9]*)}}");

    /** The parameter names used in the English text (every language must use the same set). */
    Set<String> variables(Lang lang) {
        Set<String> v = new TreeSet<>();
        Matcher m = VAR.matcher(text.get(lang));
        while (m.find()) v.add(m.group(1));
        return v;
    }

    /** Fills in the text. Refuses missing or unknown parameters, so a typo never reaches a patient. */
    String render(Lang lang, Map<String, String> params) {
        String t = text.get(lang);
        if (t == null) throw new IllegalArgumentException("template " + code + " has no " + lang.code() + " text");
        Set<String> needed = variables(lang);
        if (!needed.equals(new TreeSet<>(params.keySet())))
            throw new IllegalArgumentException("template " + code + " needs parameters " + needed + ", got " + new TreeSet<>(params.keySet()));
        for (var e : params.entrySet()) {
            String value = e.getValue();
            if (value == null || value.isBlank() || value.length() > 200 || value.contains("\n"))
                throw new IllegalArgumentException("parameter " + e.getKey() + " must be 1-200 characters on one line");
        }
        Matcher m = VAR.matcher(t);
        StringBuilder out = new StringBuilder();
        while (m.find()) m.appendReplacement(out, Matcher.quoteReplacement(params.get(m.group(1))));
        m.appendTail(out);
        return out.toString();
    }
}
