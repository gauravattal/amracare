package in.amracare.selfreg;

import in.amracare.api.Idempotent;
import in.amracare.identity.*;
import in.amracare.selfreg.SelfRegDtos.*;
import in.amracare.shared.UserError;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** DEV-024 (handbook 9ai): QR links for the working branch (SETTINGS_MANAGE) and the patient's form (no sign-in). */
@RestController
@Tag(name = "self-registration", description = "The clinic's QR form where patients register themselves")
class SelfRegController {
    private static final Set<String> START_AGAIN = Set.of("selfreg-expired", "selfreg-locked", "selfreg-done", "selfreg-link-gone");
    private final SelfRegLinks links;
    private final SelfRegistration selfreg;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    SelfRegController(SelfRegLinks links, SelfRegistration selfreg, CurrentUserProvider users, WorkingBranch branch) {
        this.links = links; this.selfreg = selfreg; this.users = users; this.branch = branch;
    }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    @GetMapping(value = "/api/selfreg-links", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "listSelfRegLinks", summary = "The working branch's self-registration links")
    List<SelfRegLink> list() { CurrentUser u = user(); return links.list(u, branch.current(u)); }

    @PostMapping(value = "/api/selfreg-links", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "createSelfRegLink", summary = "Make a self-registration link for the working branch; its address is shown only now (print it as a QR)")
    SelfRegLinkCreated create(@Valid @RequestBody NewSelfRegLink in) { CurrentUser u = user(); return links.create(u, branch.current(u), in); }

    @PostMapping(value = "/api/selfreg-links/{id}/revoke", produces = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "revokeSelfRegLink", summary = "Stop a self-registration link")
    SelfRegLink revoke(@PathVariable UUID id) { CurrentUser u = user(); return links.revoke(u, branch.current(u), id); }

    // ---------------------------------------------------------------- the patient's pages (the code is the key)

    static ResponseEntity<String> html(HttpStatus status, String body) {
        return ResponseEntity.status(status).contentType(new MediaType("text", "html", StandardCharsets.UTF_8))
            .cacheControl(CacheControl.noStore())
            .header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; form-action 'self'; base-uri 'none'; frame-ancestors 'none'")
            .header("Referrer-Policy", "no-referrer").header("X-Robots-Tag", "noindex").header("X-Content-Type-Options", "nosniff")
            .body(body);
    }

    @GetMapping("/api/r/{code}")
    ResponseEntity<String> form(@PathVariable String code, @RequestParam(required = false) String lang) {
        String path = "/api/r/" + code;
        return selfreg.open(code).map(p -> html(HttpStatus.OK, SelfRegPages.form(p, SelfRegPages.lang(lang), path, null, null)))
            .orElseGet(() -> html(HttpStatus.NOT_FOUND, SelfRegPages.gone(lang)));
    }

    @PostMapping(value = "/api/r/{code}/start", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    ResponseEntity<String> start(@PathVariable String code, @RequestParam MultiValueMap<String, String> in) {
        String path = "/api/r/" + code, lang = SelfRegPages.lang(in.getFirst("pageLang"));
        var form = new SelfRegistration.Form(in.getFirst("fullName"), in.getFirst("phone"), in.getFirst("age"), in.getFirst("sex"), in.getFirst("lang"),
            in.getFirst("locality"), in.getFirst("abhaNumber"), in.getFirst("abhaAddress"), "yes".equals(in.getFirst("agree")));
        try {
            return html(HttpStatus.OK, SelfRegPages.code(lang, path, selfreg.start(code, form), null));
        } catch (UserError e) {
            return selfreg.open(code).map(p -> html(HttpStatus.UNPROCESSABLE_ENTITY, SelfRegPages.form(p, lang, path, form, SelfRegPages.error(lang, e.code()))))
                .orElseGet(() -> html(HttpStatus.NOT_FOUND, SelfRegPages.gone(lang)));
        }
    }

    @PostMapping(value = "/api/r/{code}/confirm", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    ResponseEntity<String> confirm(@PathVariable String code, @RequestParam MultiValueMap<String, String> in) {
        String path = "/api/r/" + code, lang = SelfRegPages.lang(in.getFirst("pageLang"));
        UUID request;
        try { request = UUID.fromString(String.valueOf(in.getFirst("request"))); }
        catch (IllegalArgumentException e) { return html(HttpStatus.NOT_FOUND, SelfRegPages.gone(lang)); }
        try {
            return html(HttpStatus.OK, SelfRegPages.done(path, selfreg.confirm(code, request, in.getFirst("code"))));
        } catch (UserError e) {
            if (START_AGAIN.contains(e.code()))
                return selfreg.open(code).map(p -> html(HttpStatus.UNPROCESSABLE_ENTITY, SelfRegPages.form(p, lang, path, null, SelfRegPages.error(lang, e.code()))))
                    .orElseGet(() -> html(HttpStatus.NOT_FOUND, SelfRegPages.gone(lang)));
            String end = String.valueOf(in.getFirst("phoneEnd")).replaceAll("[^0-9]", "");
            return html(HttpStatus.UNPROCESSABLE_ENTITY, SelfRegPages.code(lang, path, new SelfRegistration.Started(request, end, lang), SelfRegPages.error(lang, e.code())));
        }
    }
}
