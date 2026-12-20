package in.amracare.privacy;

import in.amracare.privacy.PrivacyDtos.ConsentEvent;
import in.amracare.privacy.PrivacyDtos.PrivacySettings;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Map;

/** DEV-045: printable pages (the notice; the summary that answers an access request). Every value is escaped. */
final class Pages {
    private Pages() {}
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy");
    private static final String STYLE = """
            <style>body{font-family:'Noto Sans','Noto Sans Devanagari',system-ui,sans-serif;max-width:46rem;margin:1.5rem auto;padding:0 1rem;
            color:#1f2b4d;line-height:1.5}h1{font-size:1.4rem}h2{font-size:1.1rem;margin-top:1.4rem}table{border-collapse:collapse;width:100%}
            th,td{border-bottom:1px solid #d5dae4;padding:.3rem .4rem;text-align:left;vertical-align:top}.notice{white-space:pre-wrap}
            .muted{color:#4a5468;font-size:.9rem}@media print{body{margin:0}}</style>""";

    static String esc(Object o) {
        if (o == null) return "";
        return o.toString().replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;");
    }

    static String notice(String body, String lang, int version) {
        return "<!DOCTYPE html><html lang=\"" + esc(lang) + "\"><head><meta charset=\"utf-8\"><title>Privacy notice</title>" + STYLE + "</head><body>"
            + "<div class=\"notice\">" + esc(body) + "</div><p class=\"muted\">Version " + version + "</p></body></html>";
    }

    private static String day(Instant i) { return i == null ? "—" : DAY.format(i.atZone(IST)); }

    static String summary(Privacy.Summary s, PrivacySettings settings, LocalDate today) {
        Map<String, Object> p = s.patient();
        StringBuilder h = new StringBuilder("<!DOCTYPE html><html lang=\"en\"><head><meta charset=\"utf-8\"><title>Your personal data</title>")
            .append(STYLE).append("</head><body>");
        h.append("<h1>Summary of your personal data at ").append(esc(s.hospital())).append("</h1>");
        h.append("<p class=\"muted\">Given under section 11 of the Digital Personal Data Protection Act, 2023, on ").append(esc(DAY.format(today))).append(".</p>");
        h.append("<h2>Details we hold</h2><table>");
        row(h, "Name", p.get("full_name"));
        row(h, "Patient number", p.get("mrn"));
        row(h, "Sex", p.get("sex"));
        row(h, "Date of birth", p.get("birth_date"));
        row(h, "Mobile number", p.get("phone") == null ? "Not held" : p.get("phone"));
        row(h, "Area or village", p.get("locality") == null ? "Not held" : p.get("locality"));
        row(h, "Preferred language", p.get("preferred_language"));
        row(h, "Registered on", p.get("created_at") instanceof java.sql.Timestamp t ? day(t.toInstant()) : "");
        if (p.get("restricted_at") != null) row(h, "Erasure", "Contact details erased; remaining records kept as the law requires");
        h.append("</table><h2>Health and billing records</h2><table>");
        var c = s.counts();
        row(h, "Visits", c.get("visits") + (s.first() == null ? "" : " (" + day(s.first()) + " to " + day(s.last()) + ")"));
        row(h, "Prescriptions", c.get("prescriptions"));
        row(h, "Lab and investigation orders", c.get("labOrders"));
        row(h, "Bills", c.get("bills"));
        row(h, "Payments", c.get("payments"));
        row(h, "WhatsApp and SMS messages sent", c.get("messages"));
        row(h, "App messages sent", c.get("appMessages"));
        h.append("</table><p class=\"muted\">You can ask for copies of your medical records at the reception desk.</p>");
        h.append("<h2>Who your data was shared with</h2><ul>");
        h.append("<li>People at ").append(esc(s.hospital())).append(" who care for you or make your bills.</li>");
        if (settings != null) h.append("<li>Service providers working for the hospital: ").append(esc(settings.processors())).append("</li>");
        for (String l : s.links()) h.append("<li>Family member or guardian: ").append(esc(l)).append("</li>");
        h.append("<li>No other organisation, unless a law or a court required it.</li></ul>");
        h.append("<h2>Your consents</h2>");
        if (s.consents().isEmpty()) h.append("<p>None recorded.</p>");
        else {
            h.append("<table><tr><th>Date</th><th>Purpose</th><th>Choice</th><th>How</th></tr>");
            for (ConsentEvent e : s.consents())
                h.append("<tr><td>").append(esc(day(e.at()))).append("</td><td>").append(esc(e.purpose())).append("</td><td>").append(esc(e.action()))
                    .append("</td><td>").append(esc(e.channel())).append(e.givenByName() == null ? "" : ", " + esc(e.givenByName())).append("</td></tr>");
            h.append("</table>");
        }
        if (settings != null) {
            h.append("<h2>Questions or complaints</h2><p>Grievance officer: ").append(esc(settings.officerName())).append(", ")
                .append(esc(settings.officerPhone())).append(", ").append(esc(settings.officerEmail()))
                .append(". If you are not satisfied, you can complain to the Data Protection Board of India.</p>");
        }
        return h.append("</body></html>").toString();
    }

    private static void row(StringBuilder h, String k, Object v) {
        h.append("<tr><th scope=\"row\">").append(esc(k)).append("</th><td>").append(esc(v)).append("</td></tr>");
    }
}
