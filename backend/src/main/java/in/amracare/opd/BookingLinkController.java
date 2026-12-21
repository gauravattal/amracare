package in.amracare.opd;

import in.amracare.api.Idempotent;
import in.amracare.identity.*;
import in.amracare.opd.BookingLinks.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/** DEV-047: the branch's public booking links (SETTINGS_MANAGE at the working branch). */
@RestController
@Tag(name = "booking-links", description = "Public booking links for patients without the app")
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
class BookingLinkController {
    private final BookingLinks links;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    BookingLinkController(BookingLinks links, CurrentUserProvider users, WorkingBranch branch) { this.links = links; this.users = users; this.branch = branch; }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    @GetMapping("/api/booking-links")
    @Operation(operationId = "listBookingLinks", summary = "The branch's booking links, live first")
    List<BookingLink> list() { CurrentUser u = user(); return links.list(u, branch.current(u)); }

    @PostMapping(value = "/api/booking-links", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "createBookingLink", summary = "A new public booking link for the branch; the link is shown only in this answer")
    BookingLinkCreated create(@Valid @RequestBody NewBookingLink in) { CurrentUser u = user(); return links.create(u, branch.current(u), in); }

    @PostMapping("/api/booking-links/{id}/revoke")
    @Idempotent
    @Operation(operationId = "revokeBookingLink", summary = "Stop a booking link at once")
    BookingLink revoke(@PathVariable UUID id) { CurrentUser u = user(); return links.revoke(u, branch.current(u), id); }
}
