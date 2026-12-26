package in.amracare.ipd;

import in.amracare.ipd.RunningBillDtos.RunningBill;
import in.amracare.opd.PublicPages;
import io.swagger.v3.oas.annotations.Hidden;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * DEV-057 the family's running bill page (handbook 9aq): plain HTML with the patient web pages' frame and headers
 * (9ad): no scripts, images or outside resources; it reloads itself every 30 seconds. The figures come from
 * {@link RunningBills#compute}, as at the desk. It shows the patient's initials and in-patient number, never the name.
 * A wrong, stopped or expired link, or a stay that has ended, is a plain 404.
 */
@RestController
@Hidden
class FamilyPage {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("d MMM, h:mm a", Locale.ENGLISH);
    private static final Map<String, String[]> W = new LinkedHashMap<>();
    private static void w(String k, String en, String mr, String hi) { W.put(k, new String[]{en, mr, hi}); }
    static {
        w("title", "Hospital bill so far", "आतापर्यंतचे रुग्णालय बिल", "अब तक का अस्पताल बिल");
        w("patient", "Patient", "रुग्ण", "मरीज़");
        w("bed", "Bed", "बेड", "बेड");
        w("beddays", "Bed charges ({n} days)", "बेड शुल्क ({n} दिवस)", "बेड शुल्क ({n} दिन)");
        w("consumables", "Medical supplies", "वैद्यकीय साहित्य", "चिकित्सा सामग्री");
        w("package", "Package: {name}", "पॅकेज: {name}", "पैकेज: {name}");
        w("outside", "Outside the package", "पॅकेजबाहेरील", "पैकेज के बाहर");
        w("absorbed", "Borne by the hospital", "रुग्णालयाने सोसलेले", "अस्पताल द्वारा वहन");
        w("total", "Total so far", "आतापर्यंत एकूण", "अब तक कुल");
        w("held", "Deposit paid", "भरलेली अनामत", "जमा की गई राशि");
        w("left", "Deposit left", "शिल्लक अनामत", "बची हुई जमा राशि");
        w("covered", "Insurance covers ({payer})", "विमा भरणार ({payer})", "बीमा भरेगा ({payer})");
        w("share", "The family's share", "कुटुंबाचा हिस्सा", "परिवार का हिस्सा");
        w("topay", "To pay now", "आता भरायचे", "अभी भुगतान करें");
        w("low", "The deposit is running low. Please pay at the billing desk.", "अनामत कमी होत आहे. कृपया बिलिंग काउंटरवर पैसे भरा.", "जमा राशि कम हो रही है। कृपया बिलिंग काउंटर पर भुगतान करें।");
        w("nodeposit", "No deposit has been paid yet. Please pay at the billing desk.", "अजून अनामत भरलेली नाही. कृपया बिलिंग काउंटरवर पैसे भरा.", "अभी कोई जमा राशि नहीं दी गई है। कृपया बिलिंग काउंटर पर भुगतान करें।");
        w("updated", "Updated {time}. This page refreshes itself.", "{time} ला अद्ययावत. हे पान आपोआप अद्ययावत होते.", "{time} पर अपडेट। यह पेज अपने आप अपडेट होता है।");
        w("note", "Charges are added as they happen. The final bill is given at discharge.", "शुल्क जसे होतात तसे जोडले जातात. अंतिम बिल डिस्चार्जच्या वेळी मिळेल.", "शुल्क जैसे-जैसे होते हैं जोड़े जाते हैं। अंतिम बिल छुट्टी के समय मिलेगा।");
    }
    private static String t(String k, String lang) { return W.get(k)[List.of("en", "mr", "hi").indexOf(lang)]; }

    private final RunningBills bills;
    FamilyPage(RunningBills bills) { this.bills = bills; }

    @GetMapping("/api/f/{code}")
    ResponseEntity<String> page(@PathVariable String code, @RequestParam(required = false) String lang) {
        var f = bills.family(code);
        if (f.isEmpty()) return PublicPages.response(HttpStatus.NOT_FOUND, PublicPages.gone(PublicPages.lang(lang, null)));
        String l = PublicPages.lang(lang, f.get().language());
        return PublicPages.response(HttpStatus.OK, PublicPages.page(l, t("title", l), "/api/f/" + code, true, body(f.get(), l)));
    }

    static String body(RunningBills.Family f, String l) {
        RunningBill b = f.bill();
        StringBuilder h = new StringBuilder(2048);
        h.append("<h1>").append(PublicPages.esc(f.hospital())).append("</h1><p class=\"muted\">").append(PublicPages.esc(t("title", l))).append("</p>");
        h.append("<div class=\"card\"><p>").append(t("patient", l)).append(": <strong>").append(PublicPages.esc(f.initials())).append("</strong> · ")
            .append(PublicPages.esc(b.admissionNumber())).append("</p>");
        if (b.bedCode() != null) h.append("<p>").append(t("bed", l)).append(": ").append(PublicPages.esc(b.wardName())).append(" · ").append(PublicPages.esc(b.bedCode())).append("</p>");
        h.append("</div>");
        if (b.low()) h.append("<p class=\"now\">").append(t("low", l)).append("</p>");
        if (b.noDeposit()) h.append("<p class=\"now\">").append(t("nodeposit", l)).append("</p>");
        h.append("<div class=\"card\">");
        var pkg = b.stayPackage();
        if (pkg == null) {
            row(h, t("beddays", l).replace("{n}", String.valueOf(b.bedDays())), b.bedCharges(), false);
            row(h, t("consumables", l), b.consumables(), false);
        } else {   // DEV-058: the package price, then each charge outside it
            row(h, t("package", l).replace("{name}", pkg.name()), pkg.price(), false);
            if (!pkg.lines().isEmpty()) {
                h.append("<h2>").append(t("outside", l)).append("</h2>");
                for (var o : pkg.lines()) row(h, o.description() + (o.absorbed() ? " · " + t("absorbed", l) : ""), o.absorbed() ? "0.00" : o.outside(), false);
                row(h, t("outside", l), pkg.outside(), false);
            }
        }
        row(h, t("total", l), b.total(), true);
        if (b.cover() != null && !b.cover().covered().equals("0.00")) {   // DEV-071: what the insurer covers so far
            row(h, t("covered", l).replace("{payer}", b.cover().payerName()), b.cover().covered(), false);
            row(h, t("share", l), b.cover().patientShare(), true);
        }
        row(h, t("held", l), b.held(), false);
        if (b.left().startsWith("-")) row(h, t("topay", l), b.toPay(), true);
        else row(h, t("left", l), b.left(), true);
        h.append("</div><p class=\"muted\">").append(t("note", l)).append("</p><p class=\"muted\">")
            .append(PublicPages.esc(t("updated", l).replace("{time}", TIME.format(LocalDateTime.ofInstant(b.asOf(), in.amracare.shared.IstClock.IST))))).append("</p>");
        return h.toString();
    }

    private static void row(StringBuilder h, String label, String rupees, boolean strong) {
        h.append("<p>").append(PublicPages.esc(label)).append(": ").append(strong ? "<strong>" : "").append("₹").append(PublicPages.esc(rupees)).append(strong ? "</strong>" : "").append("</p>");
    }
}
