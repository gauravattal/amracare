package in.amracare.staff;

import java.util.List;
import java.util.Map;

/** DEV-021: the invitation link's page: plain HTML, no scripts, every value escaped (like the patient pages, 9ad). */
final class JoinPage {
    private JoinPage() {}

    static final Map<String, Map<String, String>> WORDS = Map.of(
        "en", Map.of("title", "Choose your password", "lead", "{hospital} has added you to AmraCare.", "login", "Your login name",
            "pw", "Choose a password", "pw2", "Type it again", "rule", "At least 10 characters, not your login name.",
            "save", "Save my password", "done", "Done. Your login is ready.", "signin", "Sign in at {link} with your login name, this password and the code sent to your mobile.",
            "gone", "This link does not work any more. Ask your hospital to send a new one."),
        "mr", Map.of("title", "तुमचा पासवर्ड निवडा", "lead", "{hospital} यांनी तुम्हाला AmraCare मध्ये जोडले आहे.", "login", "तुमचे लॉगिन नाव",
            "pw", "पासवर्ड निवडा", "pw2", "पुन्हा टाका", "rule", "किमान 10 अक्षरे, लॉगिन नाव नाही.",
            "save", "माझा पासवर्ड जतन करा", "done", "झाले. तुमचे लॉगिन तयार आहे.", "signin", "{link} वर लॉगिन नाव, हा पासवर्ड आणि मोबाइलवर आलेला कोड वापरून साइन इन करा.",
            "gone", "ही लिंक आता चालत नाही. हॉस्पिटलला नवीन लिंक पाठवायला सांगा."),
        "hi", Map.of("title", "अपना पासवर्ड चुनें", "lead", "{hospital} ने आपको AmraCare में जोड़ा है।", "login", "आपका लॉगिन नाम",
            "pw", "पासवर्ड चुनें", "pw2", "फिर से लिखें", "rule", "कम से कम 10 अक्षर, लॉगिन नाम नहीं।",
            "save", "मेरा पासवर्ड सहेजें", "done", "हो गया। आपका लॉगिन तैयार है।", "signin", "{link} पर लॉगिन नाम, यह पासवर्ड और मोबाइल पर आए कोड से साइन इन करें।",
            "gone", "यह लिंक अब नहीं चलता। अस्पताल से नया लिंक भेजने को कहें।"));

    static final Map<String, String> DIFFER = Map.of("en", "The two passwords are not the same.", "mr", "दोन्ही पासवर्ड सारखे नाहीत.",
        "hi", "दोनों पासवर्ड एक जैसे नहीं हैं।");

    /** The refusal in the page's language. */
    static String error(String lang, String code) {
        return code.equals("passwords-differ") ? DIFFER.getOrDefault(lang, DIFFER.get("en")) : w(lang, "rule");
    }

    static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;");
    }
    private static String w(String lang, String key) { return WORDS.getOrDefault(lang, WORDS.get("en")).get(key); }

    private static String page(String lang, String title, String body) {
        return "<!doctype html><html lang=\"" + esc(lang) + "\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
            + "<meta name=\"robots\" content=\"noindex\"><title>" + esc(title) + " · AmraCare</title><style>"
            + "body{font-family:system-ui,sans-serif;margin:0;padding:16px;font-size:18px;line-height:1.5;color:#111;background:#fff}"
            + "main{max-width:28rem;margin:auto}h1{font-size:1.4rem}label{display:block;margin-top:12px;font-weight:600}"
            + "input{display:block;width:100%;box-sizing:border-box;font-size:1.1rem;padding:10px;margin-top:4px;border:1px solid #555;border-radius:6px}"
            + "button{margin-top:16px;width:100%;font-size:1.1rem;padding:12px;min-height:48px;border:0;border-radius:6px;background:#0b5;color:#fff;font-weight:700}"
            + ".login{font-family:monospace;font-size:1.3rem}.err{background:#fde;border:1px solid #b00;padding:8px;border-radius:6px}.muted{color:#444}"
            + "</style></head><body><main>" + body + "</main></body></html>";
    }

    static String form(StaffJoin.Invite i, String action, String error) {
        String l = i.lang();
        return page(l, w(l, "title"), "<h1>" + esc(w(l, "title")) + "</h1>"
            + "<p>" + esc(w(l, "lead").replace("{hospital}", i.hospital())) + "</p>"
            + "<p>" + esc(w(l, "login")) + ":<br><strong class=\"login\">" + esc(i.username()) + "</strong></p>"
            + (error == null ? "" : "<p class=\"err\" role=\"alert\">" + esc(error) + "</p>")
            + "<form method=\"post\" action=\"" + esc(action) + "\">"
            + "<input type=\"hidden\" name=\"username\" value=\"" + esc(i.username()) + "\" autocomplete=\"username\">"
            + "<label for=\"pw\">" + esc(w(l, "pw")) + "</label><input id=\"pw\" name=\"password\" type=\"password\" autocomplete=\"new-password\" required minlength=\"10\">"
            + "<label for=\"pw2\">" + esc(w(l, "pw2")) + "</label><input id=\"pw2\" name=\"again\" type=\"password\" autocomplete=\"new-password\" required minlength=\"10\">"
            + "<p class=\"muted\">" + esc(w(l, "rule")) + "</p><button type=\"submit\">" + esc(w(l, "save")) + "</button></form>");
    }

    static String done(StaffJoin.Invite i, String signInUrl) {
        String l = i.lang();
        return page(l, w(l, "done"), "<h1>" + esc(w(l, "done")) + "</h1><p>" + esc(w(l, "login")) + ":<br><strong class=\"login\">" + esc(i.username()) + "</strong></p>"
            + "<p>" + esc(w(l, "signin")).replace("{link}", "<a href=\"" + esc(signInUrl) + "\">" + esc(signInUrl) + "</a>") + "</p>");
    }

    static String gone(String lang) {
        String l = List.of("en", "mr", "hi").contains(lang) ? lang : "en";
        return page(l, w(l, "title"), "<h1>" + esc(w(l, "title")) + "</h1><p>" + esc(w(l, "gone")) + "</p>");
    }
}
