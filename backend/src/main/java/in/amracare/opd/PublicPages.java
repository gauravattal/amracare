package in.amracare.opd;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/**
 * The plain patient web pages' frame for other modules (handbook 9ad): the same layout, language links, escaping and
 * headers as the token and booking pages (no scripts, images or outside resources; strict CSP; no-store; no-referrer;
 * noindex). DEV-057's family bill page uses it.
 */
public final class PublicPages {
    private PublicPages() {}

    /** en, mr or hi: the one asked for, else the fallback, else Marathi. */
    public static String lang(String asked, String fallback) { return WebPages.lang(asked, fallback); }

    public static String esc(Object o) { return WebPages.esc(o); }

    /** A whole page; {@code refresh} reloads it every 30 seconds with a meta tag. */
    public static String page(String lang, String title, String path, boolean refresh, String body) { return WebPages.page(lang, title, path, null, refresh, body); }

    /** The plain "this link does not work" page, for a 404. */
    public static String gone(String lang) { return WebPages.gone(lang); }

    public static ResponseEntity<String> response(HttpStatus status, String body) { return PatientWebController.html(status, body); }
}
