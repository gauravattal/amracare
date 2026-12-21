package in.amracare.selfreg;

import java.util.List;
import java.util.Map;

import static java.util.Map.entry;

/**
 * DEV-024: the self-registration pages. Plain HTML: no scripts, images or web fonts, styles inline, big tap targets,
 * every value escaped; English, Marathi (default) and Hindi with links at the top (like the patient pages, 9ad).
 */
final class SelfRegPages {
    private SelfRegPages() {}

    static final List<String> LANGS = List.of("mr", "hi", "en");
    static final Map<String, String> LANG_NAMES = Map.of("en", "English", "mr", "मराठी", "hi", "हिंदी");

    static final Map<String, Map<String, String>> W = Map.of(
        "en", Map.ofEntries(entry("title", "Register as a patient"), entry("lead", "Fill this in to register at {hospital}, {branch}. It takes a minute."),
            entry("name", "Full name"), entry("phone", "Mobile number"), entry("age", "Age (years)"), entry("sex", "Sex"), entry("male", "Male"),
            entry("female", "Female"), entry("other", "Other"), entry("lang", "Language for messages"), entry("locality", "Area or village (optional)"),
            entry("abha", "ABHA (optional)"), entry("abhaHint", "If you have an Ayushman Bharat Health Account, write its number or address. It is kept for later."),
            entry("abhaNumber", "ABHA number (14 digits)"), entry("abhaAddress", "ABHA address (like sunita.patil@abdm)"),
            entry("agree", "I agree that {hospital} keeps these details to treat me. The reception desk will give me the privacy notice."),
            entry("send", "Send me a code"), entry("codeLead", "We sent a 6-digit code to the mobile ending {end}."), entry("code", "Code"),
            entry("confirm", "Register me"), entry("again", "Fill in the form again"),
            entry("done", "You are registered"), entry("found", "You were already registered"), entry("yourNumber", "Your patient number"),
            entry("show", "Show this number at the reception desk. It was also sent to your mobile."),
            entry("gone", "This form no longer works. Please register at the reception desk.")),
        "mr", Map.ofEntries(entry("title", "रुग्ण म्हणून नोंदणी करा"), entry("lead", "{hospital}, {branch} येथे नोंदणीसाठी हे भरा. एक मिनिट लागतो."),
            entry("name", "पूर्ण नाव"), entry("phone", "मोबाइल नंबर"), entry("age", "वय (वर्षे)"), entry("sex", "लिंग"), entry("male", "पुरुष"),
            entry("female", "स्त्री"), entry("other", "इतर"), entry("lang", "मेसेजची भाषा"), entry("locality", "परिसर किंवा गाव (ऐच्छिक)"),
            entry("abha", "ABHA (ऐच्छिक)"), entry("abhaHint", "तुमचे आयुष्मान भारत हेल्थ अकाउंट असल्यास त्याचा नंबर किंवा पत्ता लिहा. तो पुढील वापरासाठी ठेवला जातो."),
            entry("abhaNumber", "ABHA नंबर (14 अंक)"), entry("abhaAddress", "ABHA पत्ता (उदा. sunita.patil@abdm)"),
            entry("agree", "माझ्या उपचारासाठी {hospital} ने ही माहिती ठेवावी याला माझी संमती आहे. रिसेप्शनवर मला गोपनीयता सूचना दिली जाईल."),
            entry("send", "मला कोड पाठवा"), entry("codeLead", "शेवटचे अंक {end} असलेल्या मोबाइलवर 6 अंकी कोड पाठवला आहे."), entry("code", "कोड"),
            entry("confirm", "माझी नोंदणी करा"), entry("again", "फॉर्म पुन्हा भरा"),
            entry("done", "तुमची नोंदणी झाली"), entry("found", "तुमची नोंदणी आधीच झाली आहे"), entry("yourNumber", "तुमचा रुग्ण नंबर"),
            entry("show", "हा नंबर रिसेप्शनवर दाखवा. तो तुमच्या मोबाइलवरही पाठवला आहे."),
            entry("gone", "हा फॉर्म आता चालत नाही. कृपया रिसेप्शनवर नोंदणी करा.")),
        "hi", Map.ofEntries(entry("title", "मरीज़ के रूप में पंजीकरण करें"), entry("lead", "{hospital}, {branch} में पंजीकरण के लिए यह भरें। एक मिनट लगता है।"),
            entry("name", "पूरा नाम"), entry("phone", "मोबाइल नंबर"), entry("age", "उम्र (वर्ष)"), entry("sex", "लिंग"), entry("male", "पुरुष"),
            entry("female", "महिला"), entry("other", "अन्य"), entry("lang", "मैसेज की भाषा"), entry("locality", "इलाका या गाँव (वैकल्पिक)"),
            entry("abha", "ABHA (वैकल्पिक)"), entry("abhaHint", "अगर आपका आयुष्मान भारत हेल्थ अकाउंट है तो उसका नंबर या पता लिखें। यह आगे के लिए रखा जाता है।"),
            entry("abhaNumber", "ABHA नंबर (14 अंक)"), entry("abhaAddress", "ABHA पता (जैसे sunita.patil@abdm)"),
            entry("agree", "मैं सहमत हूँ कि {hospital} मेरे इलाज के लिए यह जानकारी रखे। रिसेप्शन पर मुझे गोपनीयता सूचना दी जाएगी।"),
            entry("send", "मुझे कोड भेजें"), entry("codeLead", "आखिरी अंक {end} वाले मोबाइल पर 6 अंकों का कोड भेजा है।"), entry("code", "कोड"),
            entry("confirm", "मेरा पंजीकरण करें"), entry("again", "फ़ॉर्म फिर से भरें"),
            entry("done", "आपका पंजीकरण हो गया"), entry("found", "आपका पंजीकरण पहले से है"), entry("yourNumber", "आपका मरीज़ नंबर"),
            entry("show", "यह नंबर रिसेप्शन पर दिखाएँ। यह आपके मोबाइल पर भी भेजा गया है।"),
            entry("gone", "यह फ़ॉर्म अब नहीं चलता। कृपया रिसेप्शन पर पंजीकरण करें।")));

    /** Refusals in the page's language (the server's codes). */
    static final Map<String, Map<String, String>> ERRORS = Map.of(
        "en", Map.ofEntries(entry("selfreg-name", "Write your full name."), entry("bad-phone", "Enter a 10-digit mobile number."),
            entry("selfreg-age", "Write your age in years."), entry("selfreg-sex", "Choose male, female or other."),
            entry("selfreg-locality", "Write a shorter area name."), entry("bad-abha-number", "An ABHA number has 14 digits."),
            entry("bad-abha-address", "An ABHA address looks like sunita.patil@abdm."), entry("selfreg-agree", "Tick the box to agree."),
            entry("selfreg-limit", "Too many codes just now. Wait a little, or register at the desk."),
            entry("selfreg-code-wrong", "That code is not right. Check the message and try again."),
            entry("selfreg-expired", "The code has expired. Fill in the form again."), entry("selfreg-locked", "Too many wrong codes. Fill in the form again."),
            entry("selfreg-done", "You are registered already.")),
        "mr", Map.ofEntries(entry("selfreg-name", "तुमचे पूर्ण नाव लिहा."), entry("bad-phone", "10 अंकी मोबाइल नंबर टाका."),
            entry("selfreg-age", "तुमचे वय वर्षांत लिहा."), entry("selfreg-sex", "पुरुष, स्त्री किंवा इतर निवडा."),
            entry("selfreg-locality", "परिसराचे छोटे नाव लिहा."), entry("bad-abha-number", "ABHA नंबरमध्ये 14 अंक असतात."),
            entry("bad-abha-address", "ABHA पत्ता sunita.patil@abdm असा असतो."), entry("selfreg-agree", "संमतीसाठी चौकटीत खूण करा."),
            entry("selfreg-limit", "आत्ता खूप कोड झाले. थोडे थांबा, किंवा रिसेप्शनवर नोंदणी करा."),
            entry("selfreg-code-wrong", "हा कोड बरोबर नाही. मेसेज तपासून पुन्हा प्रयत्न करा."),
            entry("selfreg-expired", "कोडची वेळ संपली. फॉर्म पुन्हा भरा."), entry("selfreg-locked", "खूप चुकीचे कोड. फॉर्म पुन्हा भरा."),
            entry("selfreg-done", "तुमची नोंदणी आधीच झाली आहे.")),
        "hi", Map.ofEntries(entry("selfreg-name", "अपना पूरा नाम लिखें।"), entry("bad-phone", "10 अंकों का मोबाइल नंबर डालें।"),
            entry("selfreg-age", "अपनी उम्र वर्षों में लिखें।"), entry("selfreg-sex", "पुरुष, महिला या अन्य चुनें।"),
            entry("selfreg-locality", "इलाके का छोटा नाम लिखें।"), entry("bad-abha-number", "ABHA नंबर में 14 अंक होते हैं।"),
            entry("bad-abha-address", "ABHA पता sunita.patil@abdm जैसा होता है।"), entry("selfreg-agree", "सहमति के लिए बॉक्स पर निशान लगाएँ।"),
            entry("selfreg-limit", "अभी बहुत कोड हो गए। थोड़ा रुकें, या रिसेप्शन पर पंजीकरण करें।"),
            entry("selfreg-code-wrong", "यह कोड सही नहीं है। मैसेज देखकर फिर कोशिश करें।"),
            entry("selfreg-expired", "कोड का समय खत्म हो गया। फ़ॉर्म फिर से भरें।"), entry("selfreg-locked", "बहुत गलत कोड। फ़ॉर्म फिर से भरें।"),
            entry("selfreg-done", "आपका पंजीकरण पहले से है।")));

    static String lang(String asked) { return asked != null && LANGS.contains(asked) ? asked : "mr"; }
    static String w(String lang, String key) { return W.get(lang(lang)).get(key); }
    static String error(String lang, String code) { return ERRORS.get(lang(lang)).getOrDefault(code, ERRORS.get(lang(lang)).get("selfreg-code-wrong")); }

    static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;");
    }

    private static String page(String lang, String title, String path, String body) {
        StringBuilder langs = new StringBuilder("<nav class=\"langs\">");
        for (String l : LANGS) langs.append(l.equals(lang) ? "<strong>" + LANG_NAMES.get(l) + "</strong>" : "<a href=\"" + esc(path) + "?lang=" + l + "\" lang=\"" + l + "\">" + LANG_NAMES.get(l) + "</a>").append(' ');
        langs.append("</nav>");
        return "<!doctype html><html lang=\"" + esc(lang) + "\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
            + "<meta name=\"robots\" content=\"noindex\"><title>" + esc(title) + "</title><style>"
            + "body{font-family:system-ui,sans-serif;margin:0;padding:12px;font-size:18px;line-height:1.45;color:#111;background:#fff}main{max-width:30rem;margin:auto}"
            + "h1{font-size:1.35rem;margin:.4rem 0}label{display:block;margin-top:12px;font-weight:600}fieldset{border:0;padding:0;margin:12px 0 0}legend{font-weight:600}"
            + "input[type=text],input[type=tel],input:not([type]){display:block;width:100%;box-sizing:border-box;font-size:1.1rem;padding:10px;margin-top:4px;border:1px solid #555;border-radius:6px}"
            + ".choice{display:flex;gap:10px;align-items:center;font-weight:400;min-height:44px;margin:0}.choice input{width:24px;height:24px}"
            + "button{margin-top:16px;width:100%;font-size:1.1rem;padding:12px;min-height:48px;border:0;border-radius:6px;background:#0b5;color:#fff;font-weight:700}"
            + ".err{background:#fde;border:1px solid #b00;padding:8px;border-radius:6px}.muted{color:#444;font-size:.95rem}.langs{margin-bottom:8px}.langs a{padding:8px 4px}"
            + ".number{font-family:monospace;font-size:1.8rem;font-weight:700;letter-spacing:.05em;border:2px solid #111;padding:10px;text-align:center;border-radius:8px}"
            + "</style></head><body><main>" + langs + body + "</main></body></html>";
    }

    private static String radio(String name, String value, String label, String chosen) {
        return "<label class=\"choice\"><input type=\"radio\" name=\"" + name + "\" value=\"" + value + "\"" + (value.equals(chosen) ? " checked" : "") + "> " + esc(label) + "</label>";
    }

    static String form(SelfRegistration.Place p, String lang, String path, SelfRegistration.Form f, String error) {
        String l = lang(lang);
        SelfRegistration.Form v = f != null ? f : new SelfRegistration.Form("", "", "", "", l, "", "", "", false);
        String chosenLang = v.lang() != null && LANGS.contains(v.lang()) ? v.lang() : l;
        return page(l, w(l, "title"), path, "<h1>" + esc(w(l, "title")) + "</h1>"
            + "<p>" + esc(w(l, "lead").replace("{hospital}", p.hospital()).replace("{branch}", p.branch())) + "</p>"
            + (error == null ? "" : "<p class=\"err\" role=\"alert\">" + esc(error) + "</p>")
            + "<form method=\"post\" action=\"" + esc(path) + "/start\"><input type=\"hidden\" name=\"pageLang\" value=\"" + l + "\">"
            + "<label for=\"n\">" + esc(w(l, "name")) + "</label><input id=\"n\" name=\"fullName\" value=\"" + esc(v.fullName()) + "\" maxlength=\"120\" autocomplete=\"name\" required>"
            + "<label for=\"p\">" + esc(w(l, "phone")) + "</label><input id=\"p\" name=\"phone\" type=\"tel\" value=\"" + esc(v.phone()) + "\" maxlength=\"14\" autocomplete=\"tel-national\" required>"
            + "<label for=\"a\">" + esc(w(l, "age")) + "</label><input id=\"a\" name=\"age\" type=\"text\" inputmode=\"numeric\" value=\"" + esc(v.age()) + "\" maxlength=\"3\" required>"
            + "<fieldset><legend>" + esc(w(l, "sex")) + "</legend>" + radio("sex", "FEMALE", w(l, "female"), v.sex()) + radio("sex", "MALE", w(l, "male"), v.sex())
            + radio("sex", "OTHER", w(l, "other"), v.sex()) + "</fieldset>"
            + "<fieldset><legend>" + esc(w(l, "lang")) + "</legend>" + radio("lang", "mr", "मराठी", chosenLang) + radio("lang", "hi", "हिंदी", chosenLang)
            + radio("lang", "en", "English", chosenLang) + "</fieldset>"
            + "<label for=\"l\">" + esc(w(l, "locality")) + "</label><input id=\"l\" name=\"locality\" value=\"" + esc(v.locality()) + "\" maxlength=\"80\">"
            + "<fieldset><legend>" + esc(w(l, "abha")) + "</legend><p class=\"muted\">" + esc(w(l, "abhaHint")) + "</p>"
            + "<label for=\"an\">" + esc(w(l, "abhaNumber")) + "</label><input id=\"an\" name=\"abhaNumber\" type=\"text\" inputmode=\"numeric\" value=\"" + esc(v.abhaNumber()) + "\" maxlength=\"17\">"
            + "<label for=\"aa\">" + esc(w(l, "abhaAddress")) + "</label><input id=\"aa\" name=\"abhaAddress\" type=\"text\" value=\"" + esc(v.abhaAddress()) + "\" maxlength=\"40\" autocapitalize=\"none\"></fieldset>"
            + "<label class=\"choice\"><input type=\"checkbox\" name=\"agree\" value=\"yes\"" + (v.agreed() ? " checked" : "") + "> "
            + esc(w(l, "agree").replace("{hospital}", p.hospital())) + "</label>"
            + "<button type=\"submit\">" + esc(w(l, "send")) + "</button></form>");
    }

    static String code(String lang, String path, SelfRegistration.Started s, String error) {
        String l = lang(lang);
        return page(l, w(l, "title"), path, "<h1>" + esc(w(l, "title")) + "</h1>"
            + "<p>" + esc(w(l, "codeLead").replace("{end}", s.phoneEnd())) + "</p>"
            + (error == null ? "" : "<p class=\"err\" role=\"alert\">" + esc(error) + "</p>")
            + "<form method=\"post\" action=\"" + esc(path) + "/confirm\"><input type=\"hidden\" name=\"request\" value=\"" + s.requestId() + "\">"
            + "<input type=\"hidden\" name=\"pageLang\" value=\"" + l + "\"><input type=\"hidden\" name=\"phoneEnd\" value=\"" + esc(s.phoneEnd()) + "\">"
            + "<label for=\"c\">" + esc(w(l, "code")) + "</label><input id=\"c\" name=\"code\" type=\"text\" inputmode=\"numeric\" autocomplete=\"one-time-code\" maxlength=\"6\" required>"
            + "<button type=\"submit\">" + esc(w(l, "confirm")) + "</button></form>"
            + "<p><a href=\"" + esc(path) + "?lang=" + l + "\">" + esc(w(l, "again")) + "</a></p>");
    }

    static String done(String path, SelfRegistration.Done d) {
        String l = lang(d.lang());
        return page(l, w(l, d.existing() ? "found" : "done"), path, "<h1>" + esc(w(l, d.existing() ? "found" : "done")) + "</h1>"
            + "<p>" + esc(d.fullName()) + " · " + esc(d.hospital()) + ", " + esc(d.branch()) + "</p>"
            + "<p>" + esc(w(l, "yourNumber")) + ":</p><p class=\"number\">" + esc(d.number()) + "</p><p>" + esc(w(l, "show")) + "</p>");
    }

    static String gone(String lang) {
        String l = lang(lang);
        return page(l, w(l, "title"), "", "<h1>" + esc(w(l, "title")) + "</h1><p>" + esc(w(l, "gone")) + "</p>");
    }
}
