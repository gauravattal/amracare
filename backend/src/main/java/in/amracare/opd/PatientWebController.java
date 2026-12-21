package in.amracare.opd;

import io.swagger.v3.oas.annotations.Hidden;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;

/**
 * DEV-047 (handbook 9ad): the patient pages, open without sign-in (SecurityConfig): GET /api/t/{code} (the live token
 * status), GET /api/book/{code} (sessions; ?session= its free times; &slot= the details form), POST
 * /api/book/{code}/start (sends the code), POST /api/book/{code}/confirm (books). Plain HTML, strict CSP, never cached,
 * no referrer (the link's code stays off other sites), not indexed. A wrong or stopped link is a plain 404.
 */
@RestController
@Hidden
class PatientWebController {
    private final PatientWeb web;
    PatientWebController(PatientWeb web) { this.web = web; }

    static ResponseEntity<String> html(HttpStatus status, String body) {
        return ResponseEntity.status(status).contentType(new MediaType("text", "html", StandardCharsets.UTF_8))
            .cacheControl(CacheControl.noStore())
            .header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; form-action 'self'; base-uri 'none'; frame-ancestors 'none'")
            .header("Referrer-Policy", "no-referrer").header("X-Robots-Tag", "noindex").header("X-Content-Type-Options", "nosniff")
            .body(body);
    }

    @GetMapping("/api/t/{code}")
    ResponseEntity<String> token(@PathVariable String code, @RequestParam(required = false) String lang) {
        String path = "/api/t/" + code;
        return web.token(code)
            .map(s -> html(HttpStatus.OK, WebPages.token(s, WebPages.lang(lang, s.lang()), path)))
            .orElseGet(() -> html(HttpStatus.NOT_FOUND, WebPages.gone(WebPages.lang(lang, "mr"))));
    }

    @GetMapping("/api/book/{code}")
    ResponseEntity<String> book(@PathVariable String code, @RequestParam(required = false) String lang,
                                @RequestParam(required = false) String session, @RequestParam(required = false) String slot) {
        String l = WebPages.lang(lang, "mr"), path = "/api/book/" + code;
        if (session == null)
            return web.home(code).map(h -> html(HttpStatus.OK, WebPages.bookingHome(h, l, path))).orElseGet(() -> html(HttpStatus.NOT_FOUND, WebPages.gone(l)));
        var sl = web.slots(code, session);
        if (sl.isEmpty()) return web.home(code).map(h -> html(HttpStatus.OK, WebPages.bookingHome(h, l, path))).orElseGet(() -> html(HttpStatus.NOT_FOUND, WebPages.gone(l)));
        String chosen = slot != null && sl.get().free().stream().anyMatch(t -> t.toString().equals(slot)) ? slot : null;
        return html(HttpStatus.OK, WebPages.bookingSlots(sl.get(), l, path, chosen, null, slot != null && chosen == null ? "slot-taken" : null));
    }

    @PostMapping(value = "/api/book/{code}/start", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    ResponseEntity<String> start(@PathVariable String code, @RequestParam(required = false) String session, @RequestParam(required = false) String slot,
                                 @RequestParam(required = false) String name, @RequestParam(required = false) String phone,
                                 @RequestParam(required = false) String age, @RequestParam(required = false) String sex,
                                 @RequestParam(required = false) String lang) {
        String l = WebPages.lang(lang, "mr"), path = "/api/book/" + code;
        var form = new PatientWeb.Form(session, slot, name, phone, age, sex, l);
        var r = web.start(code, form);
        if (r.isEmpty()) return web.home(code).map(h -> html(HttpStatus.OK, WebPages.bookingHome(h, l, path))).orElseGet(() -> html(HttpStatus.NOT_FOUND, WebPages.gone(l)));
        if (r.get().bookingId() != null) return html(HttpStatus.OK, WebPages.bookingCode(l, path, r.get().bookingId(), r.get().maskedPhone(), null));
        var sl = web.slots(code, session).orElse(null);
        if (sl == null) return html(HttpStatus.OK, WebPages.bookingFailed(l, path, r.get().error()));
        boolean slotGone = "slot-taken".equals(r.get().error());
        return html(HttpStatus.UNPROCESSABLE_ENTITY, WebPages.bookingSlots(sl, l, path, slotGone ? null : slot, form, r.get().error()));
    }

    @PostMapping(value = "/api/book/{code}/confirm", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    ResponseEntity<String> confirm(@PathVariable String code, @RequestParam(required = false) String booking,
                                   @RequestParam(name = "code", required = false) String otp, @RequestParam(required = false) String lang) {
        String l = WebPages.lang(lang, "mr"), path = "/api/book/" + code;
        var r = web.confirm(code, booking == null ? "" : booking, otp);
        if (r.isEmpty()) return html(HttpStatus.NOT_FOUND, WebPages.gone(l));
        var c = r.get();
        if (c.booked() != null) return html(HttpStatus.OK, WebPages.booked(c.booked(), l, path));
        if ("wrong-code".equals(c.error())) return html(HttpStatus.UNPROCESSABLE_ENTITY, WebPages.bookingCode(l, path, java.util.UUID.fromString(booking), c.maskedPhone(), c.error()));
        return html(HttpStatus.UNPROCESSABLE_ENTITY, WebPages.bookingFailed(l, path, c.error()));
    }
}
