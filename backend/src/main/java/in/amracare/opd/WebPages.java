package in.amracare.opd;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.*;

/**
 * DEV-047 (handbook 9ad): the patient pages as plain HTML, for a basic Android browser on 3G. No JavaScript, no
 * images, no web fonts (the phone's own fonts carry Devanagari), styles inline; each page is a few kilobytes. Every
 * value is escaped. Words in English, Marathi and Hindi; the language links keep the page.
 */
final class WebPages {
    private WebPages() {}

    static final List<String> LANGS = List.of("en", "mr", "hi");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH);

    private static final Map<String, String[]> W = new LinkedHashMap<>();   // key → en, mr, hi
    private static void w(String k, String en, String mr, String hi) { W.put(k, new String[]{en, mr, hi}); }
    static {
        w("title.token", "Your token", "तुमचा टोकन", "आपका टोकन");
        w("token", "Token", "टोकन", "टोकन");
        w("with", "with", "यांच्याकडे", "के पास");
        w("room", "Room", "खोली", "कमरा");
        w("serving", "Now with the doctor", "आता डॉक्टरांकडे", "अभी डॉक्टर के पास");
        w("none", "Nobody yet", "अजून कोणी नाही", "अभी कोई नहीं");
        w("ahead", "Patients before you", "तुमच्या आधी रुग्ण", "आपसे पहले मरीज़");
        w("s.WAITING", "Please wait. We will message you when your turn is near.", "कृपया थांबा. तुमचा नंबर जवळ आल्यावर आम्ही संदेश पाठवू.", "कृपया प्रतीक्षा करें। आपकी बारी नज़दीक आने पर हम संदेश भेजेंगे।");
        w("s.NEXT", "You are next. Please be near the doctor's room.", "पुढचा नंबर तुमचा आहे. कृपया डॉक्टरांच्या खोलीजवळ थांबा.", "अगली बारी आपकी है। कृपया डॉक्टर के कमरे के पास रहें।");
        w("s.CALLED", "It is your turn now. Please go in.", "आता तुमचा नंबर आहे. कृपया आत जा.", "अब आपकी बारी है। कृपया अंदर जाएँ।");
        w("s.DONE", "Your visit is done. Thank you.", "तुमची भेट पूर्ण झाली. धन्यवाद.", "आपकी मुलाक़ात पूरी हुई। धन्यवाद।");
        w("s.SKIPPED", "You missed your turn. Please speak to reception.", "तुमचा नंबर गेला. कृपया रिसेप्शनशी बोला.", "आपकी बारी निकल गई। कृपया रिसेप्शन से बात करें।");
        w("s.NO_SHOW", "You missed your turn and the clinic has closed.", "तुमचा नंबर गेला आणि ओपीडी बंद झाली.", "आपकी बारी निकल गई और ओपीडी बंद हो गई।");
        w("s.CANCELLED", "This token was cancelled. Please speak to reception.", "हा टोकन रद्द झाला. कृपया रिसेप्शनशी बोला.", "यह टोकन रद्द हो गया। कृपया रिसेप्शन से बात करें।");
        w("s.MOVED", "The doctor is not available. Your token moved to {doctor}: new token {number}.", "डॉक्टर उपलब्ध नाहीत. तुमचा टोकन {doctor} यांच्याकडे गेला: नवीन टोकन {number}.", "डॉक्टर उपलब्ध नहीं हैं। आपका टोकन {doctor} के पास गया: नया टोकन {number}।");
        w("late", "The doctor is running about {n} minutes late.", "डॉक्टरांना सुमारे {n} मिनिटे उशीर होत आहे.", "डॉक्टर लगभग {n} मिनट देर से हैं।");
        w("updated", "Updated {time}. This page updates itself every 30 seconds.", "{time} ला अद्ययावत. हे पान दर 30 सेकंदांनी स्वतः अद्ययावत होते.", "{time} पर अद्यतन। यह पेज हर 30 सेकंड में अपने आप अद्यतन होता है।");
        w("refresh", "Refresh", "पुन्हा पाहा", "फिर देखें");
        w("gone", "This link has expired or is not right. Please ask at reception.", "ही लिंक संपली आहे किंवा चुकीची आहे. कृपया रिसेप्शनवर विचारा.", "यह लिंक समाप्त हो गई है या ग़लत है। कृपया रिसेप्शन पर पूछें।");
        w("title.book", "Book an appointment", "अपॉइंटमेंट बुक करा", "अपॉइंटमेंट बुक करें");
        w("choose", "Choose a doctor and a time", "डॉक्टर आणि वेळ निवडा", "डॉक्टर और समय चुनें");
        w("free", "{n} times free", "{n} वेळा मोकळ्या", "{n} समय ख़ाली");
        w("full", "Full", "पूर्ण भरले", "भर गया");
        w("nothing", "No doctor sessions can be booked in the next 7 days. Please call the hospital.", "पुढील 7 दिवसांत बुक करता येईल असे सत्र नाही. कृपया हॉस्पिटलला फोन करा.", "अगले 7 दिनों में बुक करने लायक कोई सत्र नहीं है। कृपया अस्पताल को फ़ोन करें।");
        w("times", "Choose a time", "वेळ निवडा", "समय चुनें");
        w("back", "Back", "मागे", "वापस");
        w("yours", "Your details", "तुमचे तपशील", "आपका विवरण");
        w("name", "Patient's full name", "रुग्णाचे पूर्ण नाव", "मरीज़ का पूरा नाम");
        w("phone", "Mobile number (a code will be sent to it)", "मोबाइल क्रमांक (त्यावर कोड पाठवला जाईल)", "मोबाइल नंबर (उस पर कोड भेजा जाएगा)");
        w("age", "Age in years", "वय (वर्षे)", "आयु (वर्ष)");
        w("sex", "Sex", "लिंग", "लिंग");
        w("female", "Female", "स्त्री", "महिला");
        w("male", "Male", "पुरुष", "पुरुष");
        w("other", "Other", "इतर", "अन्य");
        w("send", "Send me the code", "मला कोड पाठवा", "मुझे कोड भेजें");
        w("privacy", "The hospital uses these details to book and remind you; see its privacy notice at reception.", "हॉस्पिटल हे तपशील बुकिंग आणि आठवणीसाठी वापरते; गोपनीयता सूचना रिसेप्शनवर पाहा.", "अस्पताल ये विवरण बुकिंग और याद दिलाने के लिए उपयोग करता है; गोपनीयता सूचना रिसेप्शन पर देखें।");
        w("code", "Enter the 6-digit code sent to {phone}", "{phone} वर पाठवलेला 6 अंकी कोड टाका", "{phone} पर भेजा गया 6 अंकों का कोड डालें");
        w("codeLabel", "Code", "कोड", "कोड");
        w("confirm", "Confirm the booking", "बुकिंग निश्चित करा", "बुकिंग पक्की करें");
        w("booked", "Booked", "बुकिंग झाली", "बुकिंग हो गई");
        w("bookedLead", "{name}, your appointment is booked. Please come 15 minutes early and show this at reception.", "{name}, तुमची अपॉइंटमेंट बुक झाली. कृपया 15 मिनिटे आधी या आणि हे रिसेप्शनवर दाखवा.", "{name}, आपकी अपॉइंटमेंट बुक हो गई। कृपया 15 मिनट पहले आएँ और यह रिसेप्शन पर दिखाएँ।");
        w("again", "Book another", "आणखी एक बुक करा", "एक और बुक करें");
        w("e.name", "Write the patient's name in letters.", "रुग्णाचे नाव अक्षरांत लिहा.", "मरीज़ का नाम अक्षरों में लिखें।");
        w("e.phone", "Write a 10-digit mobile number.", "10 अंकी मोबाइल क्रमांक लिहा.", "10 अंकों का मोबाइल नंबर लिखें।");
        w("e.age", "Write the age in years (0 to 120).", "वय वर्षांत लिहा (0 ते 120).", "आयु वर्षों में लिखें (0 से 120)।");
        w("e.sex", "Choose female, male or other.", "स्त्री, पुरुष किंवा इतर निवडा.", "महिला, पुरुष या अन्य चुनें।");
        w("e.slot-taken", "Someone just booked that time. Choose another.", "ही वेळ आत्ताच कोणीतरी बुक केली. दुसरी निवडा.", "यह समय अभी किसी ने बुक कर लिया। दूसरा चुनें।");
        w("e.too-many-codes", "Too many codes for this number. Try again in an hour or call the hospital.", "या नंबरसाठी खूप कोड झाले. एका तासाने प्रयत्न करा किंवा हॉस्पिटलला फोन करा.", "इस नंबर के लिए बहुत कोड हो गए। एक घंटे बाद कोशिश करें या अस्पताल को फ़ोन करें।");
        w("e.busy", "Many people are booking right now. Try again in a few minutes.", "आत्ता बरेच लोक बुक करत आहेत. काही मिनिटांनी प्रयत्न करा.", "अभी बहुत लोग बुक कर रहे हैं। कुछ मिनट बाद कोशिश करें।");
        w("e.wrong-code", "That code is not right. Check the message and try again.", "हा कोड बरोबर नाही. संदेश तपासा आणि पुन्हा प्रयत्न करा.", "यह कोड सही नहीं है। संदेश जाँचें और फिर कोशिश करें।");
        w("e.expired", "The code has expired. Please start again.", "कोडची वेळ संपली. कृपया पुन्हा सुरू करा.", "कोड का समय समाप्त हो गया। कृपया फिर से शुरू करें।");
        w("e.too-many-tries", "Too many wrong codes. Please start again.", "खूप चुकीचे कोड. कृपया पुन्हा सुरू करा.", "बहुत ग़लत कोड। कृपया फिर से शुरू करें।");
        w("e.used", "This booking was already finished.", "ही बुकिंग आधीच पूर्ण झाली.", "यह बुकिंग पहले ही पूरी हो चुकी है।");
        w("e.already-booked", "This patient already has an appointment in that session.", "या रुग्णाची त्या सत्रात आधीच अपॉइंटमेंट आहे.", "इस मरीज़ की उस सत्र में पहले से अपॉइंटमेंट है।");
        w("e.session-full", "That session is full now. Choose another.", "ते सत्र आता भरले आहे. दुसरे निवडा.", "वह सत्र अब भर गया है। दूसरा चुनें।");
        w("e.other", "That did not work. Please try again or call the hospital.", "ते झाले नाही. पुन्हा प्रयत्न करा किंवा हॉस्पिटलला फोन करा.", "यह नहीं हुआ। फिर से कोशिश करें या अस्पताल को फ़ोन करें।");
    }

    static String lang(String asked, String fallback) { return asked != null && LANGS.contains(asked) ? asked : fallback != null && LANGS.contains(fallback) ? fallback : "mr"; }

    static String t(String key, String lang) {
        String[] v = W.get(key);
        if (v == null) v = W.get("e.other");
        return v[LANGS.indexOf(lang)];
    }

    static String esc(Object o) {
        if (o == null) return "";
        return o.toString().replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;");
    }
    static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }
    private static String fill(String s, Map<String, Object> v) { for (var e : v.entrySet()) s = s.replace("{" + e.getKey() + "}", String.valueOf(e.getValue())); return s; }

    static String day(LocalDate d, String lang) {
        Locale l = switch (lang) { case "mr" -> Locale.forLanguageTag("mr-IN"); case "hi" -> Locale.forLanguageTag("hi-IN"); default -> Locale.ENGLISH; };
        return d.getDayOfWeek().getDisplayName(TextStyle.SHORT, l) + " " + d.getDayOfMonth() + " " + d.getMonth().getDisplayName(TextStyle.SHORT, l);
    }
    static String time(LocalDateTime t) { return TIME.format(t); }

    private static final String CSS = "body{margin:0;font:16px/1.45 system-ui,sans-serif;color:#1f2b4d;background:#f6f7fb}"
        + "main{max-width:30rem;margin:0 auto;padding:12px}h1{font-size:20px;margin:6px 0}h2{font-size:17px;margin:14px 0 6px}"
        + ".card{background:#fff;border:1px solid #d5dae4;border-radius:8px;padding:12px;margin:10px 0}"
        + ".big{font-size:56px;font-weight:700;line-height:1.1;color:#1f2b4d;margin:4px 0}.card p{margin:4px 0}.muted{color:#4a5468;font-size:14px}"
        + ".now{background:#fff4e5;border-left:4px solid #e8751a;padding:10px;border-radius:6px;font-weight:600}"
        + ".err{background:#fde8e8;border-left:4px solid #b42318;padding:10px;border-radius:6px}"
        + "a{color:#1d4ed8}.btn,button{display:block;width:100%;box-sizing:border-box;min-height:48px;margin:8px 0;padding:12px;font:inherit;"
        + "font-weight:600;border-radius:8px;border:0;background:#1f2b4d;color:#fff;text-align:center;text-decoration:none}"
        + ".alt{background:#fff;color:#1f2b4d;border:1px solid #1f2b4d}label{display:block;margin-top:10px;font-weight:600}"
        + "input,select{display:block;width:100%;box-sizing:border-box;min-height:44px;font:inherit;padding:8px;border:1px solid #8a93a6;border-radius:6px;background:#fff}"
        + "ul{list-style:none;padding:0;margin:0}.slots a{display:inline-block;min-width:5.5em;margin:4px;padding:10px;border:1px solid #1f2b4d;border-radius:6px;text-align:center;text-decoration:none}"
        + "nav{font-size:14px;text-align:right}nav a{margin-left:10px}";

    /** The page frame: language links that keep the same page, then the content. */
    static String page(String lang, String title, String path, String query, boolean refresh, String body) {
        StringBuilder h = new StringBuilder(4096);
        h.append("<!DOCTYPE html><html lang=\"").append(lang).append("\"><head><meta charset=\"utf-8\">")
            .append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><meta name=\"robots\" content=\"noindex\">");
        if (refresh) h.append("<meta http-equiv=\"refresh\" content=\"30\">");
        h.append("<title>").append(esc(title)).append("</title><style>").append(CSS).append("</style></head><body><main><nav aria-label=\"Language\">");
        String[] names = {"English", "मराठी", "हिंदी"};
        for (int i = 0; i < 3; i++) {
            String l = LANGS.get(i);
            if (l.equals(lang)) h.append("<strong>").append(names[i]).append("</strong> ");
            else h.append("<a lang=\"").append(l).append("\" href=\"").append(esc(path + "?lang=" + l + (query == null ? "" : "&" + query))).append("\">").append(names[i]).append("</a> ");
        }
        return h.append("</nav>").append(body).append("</main></body></html>").toString();
    }

    static String gone(String lang) {
        return page(lang, "AmraCare", "", null, false, "<div class=\"card\"><p>" + esc(t("gone", lang)) + "</p></div>");
    }

    // ---------------------------------------------------------------- the token page

    static String token(PatientWeb.TokenStatus s, String lang, String path) {
        StringBuilder b = new StringBuilder();
        b.append("<h1>").append(esc(s.hospital())).append("</h1><p class=\"muted\">").append(esc(s.branch())).append("</p>");
        b.append("<div class=\"card\"><p class=\"muted\">").append(esc(t("token", lang))).append("</p><p class=\"big\">").append(s.number()).append("</p><p>")
            .append(doctorWith(s.doctor(), lang)).append(", ").append(esc(s.specialty()));
        if (s.room() != null && !s.room().isBlank()) b.append(" · ").append(esc(t("room", lang))).append(" ").append(esc(s.room()));
        b.append("<br>").append(esc(day(s.date(), lang))).append(", ").append(esc(time(s.start()))).append("–").append(esc(time(s.end()))).append("</p></div>");

        String state;
        if (s.state() == QueueDtos.TokenStatus.MOVED)
            state = fill(t("s.MOVED", lang), Map.of("doctor", esc(s.movedToDoctor() == null ? "" : s.movedToDoctor()), "number", s.movedToNumber() == null ? "" : s.movedToNumber()));
        else if (s.state() == QueueDtos.TokenStatus.WAITING && s.ahead() != null && s.ahead() == 0) state = esc(t("s.NEXT", lang));
        else state = esc(t("s." + s.state().name(), lang));
        b.append("<p class=\"now\" role=\"status\">").append(state).append("</p>");
        if (s.lateMinutes() != null && s.live()) b.append("<p class=\"err\">").append(esc(fill(t("late", lang), Map.of("n", s.lateMinutes())))).append("</p>");
        if (s.live()) {
            b.append("<div class=\"card\"><p class=\"muted\">").append(esc(t("serving", lang))).append("</p><p class=\"big\">")
                .append(s.nowServing() == null ? "<span style=\"font-size:20px\">" + esc(t("none", lang)) + "</span>" : s.nowServing()).append("</p>");
            if (s.state() == QueueDtos.TokenStatus.WAITING && s.ahead() != null)
                b.append("<p>").append(esc(t("ahead", lang))).append(": <strong>").append(s.ahead()).append("</strong></p>");
            b.append("</div>");
        }
        b.append("<p class=\"muted\">").append(esc(fill(t("updated", lang), Map.of("time", time(s.updated()))))).append("</p>");
        b.append("<a class=\"btn alt\" href=\"").append(esc(path + "?lang=" + lang)).append("\">").append(esc(t("refresh", lang))).append("</a>");
        return page(lang, t("title.token", lang) + " " + s.number(), path, null, s.live(), b.toString());
    }

    // ---------------------------------------------------------------- the booking pages

    static String bookingHome(PatientWeb.Home h, String lang, String path) {
        StringBuilder b = new StringBuilder();
        b.append("<h1>").append(esc(t("title.book", lang))).append("</h1><p>").append(esc(h.hospital())).append(" · ").append(esc(h.branch())).append("</p>");
        if (h.sessions().isEmpty()) return page(lang, t("title.book", lang), path, null, false, b.append("<div class=\"card\"><p>").append(esc(t("nothing", lang))).append("</p></div>").toString());
        b.append("<h2>").append(esc(t("choose", lang))).append("</h2>");
        LocalDate current = null;
        for (var s : h.sessions()) {
            if (!s.date().equals(current)) {
                if (current != null) b.append("</ul>");
                current = s.date();
                b.append("<h2>").append(esc(day(s.date(), lang))).append("</h2><ul>");
            }
            b.append("<li class=\"card\"><strong>").append(esc(s.doctor())).append("</strong>, ").append(esc(s.specialty())).append("<br>")
                .append(esc(time(s.start()))).append("–").append(esc(time(s.end()))).append(" · ");
            if (s.free() > 0) b.append("<a href=\"").append(esc(path + "?lang=" + lang + "&session=" + enc(s.key()))).append("\">")
                .append(esc(fill(t("free", lang), Map.of("n", s.free())))).append("</a>");
            else b.append(esc(t("full", lang)));
            b.append("</li>");
        }
        b.append("</ul>");
        return page(lang, t("title.book", lang), path, null, false, b.toString());
    }

    /** The slots of a session, and the details form once a time is chosen. */
    static String bookingSlots(PatientWeb.Slots sl, String lang, String path, String chosen, PatientWeb.Form form, String error) {
        var s = sl.session();
        StringBuilder b = new StringBuilder();
        b.append("<h1>").append(esc(t("title.book", lang))).append("</h1><p>").append(esc(sl.hospital())).append(" · ").append(esc(sl.branch())).append("</p>")
            .append("<div class=\"card\"><strong>").append(esc(s.doctor())).append("</strong>, ").append(esc(s.specialty())).append("<br>")
            .append(esc(day(s.date(), lang))).append("</div>");
        if (error != null) b.append("<p class=\"err\" role=\"alert\">").append(esc(t("e." + error, lang))).append("</p>");
        String base = path + "?lang=" + lang + "&session=" + enc(s.key());
        if (chosen == null) {
            b.append("<h2>").append(esc(t("times", lang))).append("</h2><div class=\"slots\">");
            for (var t : sl.free()) b.append("<a href=\"").append(esc(base + "&slot=" + enc(t.toString()))).append("\">").append(esc(time(t))).append("</a>");
            b.append("</div>");
            if (sl.free().isEmpty()) b.append("<p>").append(esc(t("full", lang))).append("</p>");
        } else {
            var f = form == null ? new PatientWeb.Form(s.key(), chosen, "", "", "", "", lang) : form;
            b.append("<h2>").append(esc(time(LocalDateTime.parse(chosen)))).append(" · ").append(esc(t("yours", lang))).append("</h2>")
                .append("<form method=\"post\" action=\"").append(esc(path + "/start")).append("\">")
                .append(hidden("session", s.key())).append(hidden("slot", chosen)).append(hidden("lang", lang))
                .append("<label for=\"n\">").append(esc(t("name", lang))).append("</label><input id=\"n\" name=\"name\" required maxlength=\"100\" autocomplete=\"name\" value=\"").append(esc(f.name())).append("\">")
                .append("<label for=\"p\">").append(esc(t("phone", lang))).append("</label><input id=\"p\" name=\"phone\" required type=\"tel\" inputmode=\"numeric\" maxlength=\"14\" autocomplete=\"tel\" value=\"").append(esc(f.phone())).append("\">")
                .append("<label for=\"a\">").append(esc(t("age", lang))).append("</label><input id=\"a\" name=\"age\" required inputmode=\"numeric\" maxlength=\"3\" value=\"").append(esc(f.age())).append("\">")
                .append("<label for=\"s\">").append(esc(t("sex", lang))).append("</label><select id=\"s\" name=\"sex\" required><option value=\"\"></option>");
            for (var o : List.of("FEMALE", "MALE", "OTHER"))
                b.append("<option value=\"").append(o).append("\"").append(o.equals(f.sex()) ? " selected" : "").append(">").append(esc(t(o.toLowerCase(Locale.ROOT), lang))).append("</option>");
            b.append("</select><p class=\"muted\">").append(esc(t("privacy", lang))).append("</p><button type=\"submit\">").append(esc(t("send", lang))).append("</button></form>");
        }
        b.append("<a class=\"btn alt\" href=\"").append(esc(chosen == null ? path + "?lang=" + lang : base)).append("\">").append(esc(t("back", lang))).append("</a>");
        return page(lang, t("title.book", lang), path, "session=" + enc(s.key()) + (chosen == null ? "" : "&slot=" + enc(chosen)), false, b.toString());
    }

    static String bookingCode(String lang, String path, UUID bookingId, String masked, String error) {
        StringBuilder b = new StringBuilder("<h1>").append(esc(t("title.book", lang))).append("</h1>");
        if (error != null) b.append("<p class=\"err\" role=\"alert\">").append(esc(t("e." + error, lang))).append("</p>");
        b.append("<form method=\"post\" action=\"").append(esc(path + "/confirm")).append("\">").append(hidden("booking", bookingId.toString())).append(hidden("lang", lang))
            .append("<label for=\"c\">").append(esc(fill(t("code", lang), Map.of("phone", masked == null ? "" : masked)))).append("</label>")
            .append("<input id=\"c\" name=\"code\" required inputmode=\"numeric\" autocomplete=\"one-time-code\" maxlength=\"6\" pattern=\"[0-9]{6}\">")
            .append("<button type=\"submit\">").append(esc(t("confirm", lang))).append("</button></form>")
            .append("<a class=\"btn alt\" href=\"").append(esc(path + "?lang=" + lang)).append("\">").append(esc(t("back", lang))).append("</a>");
        return page(lang, t("title.book", lang), path, null, false, b.toString());
    }

    static String bookingFailed(String lang, String path, String error) {
        return page(lang, t("title.book", lang), path, null, false, "<h1>" + esc(t("title.book", lang)) + "</h1><p class=\"err\" role=\"alert\">"
            + esc(t("e." + error, lang)) + "</p><a class=\"btn\" href=\"" + esc(path + "?lang=" + lang) + "\">" + esc(t("again", lang)) + "</a>");
    }

    static String booked(PatientWeb.Booked k, String lang, String path) {
        String body = "<h1>" + esc(t("booked", lang)) + "</h1><p class=\"now\" role=\"status\">" + esc(fill(t("bookedLead", lang), Map.of("name", k.patientName()))) + "</p>"
            + "<div class=\"card\"><p class=\"big\" style=\"font-size:36px\">" + esc(time(k.slot())) + "</p><p>" + esc(day(k.slot().toLocalDate(), lang)) + "<br><strong>"
            + esc(k.doctor()) + "</strong>, " + esc(k.specialty()) + "<br>" + esc(k.hospital()) + " · " + esc(k.branch()) + "</p></div>"
            + "<a class=\"btn alt\" href=\"" + esc(path + "?lang=" + lang) + "\">" + esc(t("again", lang)) + "</a>";
        return page(lang, t("booked", lang), path, null, false, body);
    }

    /** "with Dr X" in English; "Dr X यांच्याकडे" / "Dr X के पास" in Marathi and Hindi (the word follows the name). */
    static String doctorWith(String doctor, String lang) {
        String name = "<strong>" + esc(doctor) + "</strong>";
        return "en".equals(lang) ? esc(t("with", lang)) + " " + name : name + " " + esc(t("with", lang));
    }

    private static String hidden(String name, String value) { return "<input type=\"hidden\" name=\"" + name + "\" value=\"" + esc(value) + "\">"; }
}
