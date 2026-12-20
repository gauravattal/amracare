package in.amracare.billing;

import in.amracare.api.Idempotent;
import in.amracare.billing.PaymentDtos.*;
import in.amracare.identity.*;
import in.amracare.shared.UserError;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

/** DEV-041 payments, refunds and the gateway's webhook. Payments checks the permissions; the webhook checks the signature. */
@RestController
@Tag(name = "payments", description = "Payments against bills, refunds and credit notes")
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
class PaymentController {
    private final Payments payments;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;
    private final ObjectProvider<FakePaymentGateway> fake;
    private final JsonMapper json = JsonMapper.builder().build();

    PaymentController(Payments payments, CurrentUserProvider users, WorkingBranch branch, ObjectProvider<FakePaymentGateway> fake) {
        this.payments = payments; this.users = users; this.branch = branch; this.fake = fake;
    }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    @GetMapping("/api/bills/{id}/account")
    @Operation(operationId = "getBillAccount", summary = "What was paid and refunded on a bill, what is due, and any UPI payment waiting")
    Account account(@PathVariable UUID id) { CurrentUser u = user(); return payments.account(u, branch.current(u), id); }

    @PostMapping(value = "/api/bills/{id}/payments/cash", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "payCash", summary = "Take cash against a final bill (PAYMENT_COLLECT); a receipt number is given")
    Payment cash(@PathVariable UUID id, @Valid @RequestBody CashOrCard in) { CurrentUser u = user(); return payments.cash(u, branch.current(u), id, in); }

    @PostMapping(value = "/api/bills/{id}/payments/card", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "payCard", summary = "Record a card machine payment with its approval number")
    Payment card(@PathVariable UUID id, @Valid @RequestBody CashOrCard in) { CurrentUser u = user(); return payments.card(u, branch.current(u), id, in); }

    @PostMapping(value = "/api/bills/{id}/payments/upi", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "startUpi", summary = "Start a UPI payment through the gateway: a QR to scan; it waits until the gateway says paid")
    UpiPayment upi(@PathVariable UUID id, @Valid @RequestBody UpiStart in) { CurrentUser u = user(); return payments.startUpi(u, branch.current(u), id, in); }

    @PostMapping(value = "/api/bills/{id}/payments/credit-note", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "payWithCreditNote", summary = "Use the patient's credit note (a return) against the bill")
    Payment creditNote(@PathVariable UUID id, @Valid @RequestBody UseCreditNote in) { CurrentUser u = user(); return payments.useCreditNote(u, branch.current(u), id, in); }

    @PostMapping("/api/payments/{id}/check")
    @Idempotent
    @Operation(operationId = "checkUpi", summary = "EC-38: ask the gateway now whether a UPI payment was paid")
    Payment check(@PathVariable UUID id) { CurrentUser u = user(); return payments.checkUpi(u, branch.current(u), id); }

    @PostMapping(value = "/api/payments/{id}/cancel", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "cancelUpi", summary = "Stop waiting for a UPI payment (the gateway is asked first)")
    Payment cancel(@PathVariable UUID id, @Valid @RequestBody CancelUpi in) { CurrentUser u = user(); return payments.cancelUpi(u, branch.current(u), id, in); }

    @GetMapping(value = "/api/payments/{id}/receipt", produces = MediaType.TEXT_HTML_VALUE)
    @Operation(operationId = "printReceipt", summary = "A paid payment's receipt as a page to print")
    ResponseEntity<String> receipt(@PathVariable UUID id) {
        CurrentUser u = user();
        return ResponseEntity.ok().contentType(new MediaType("text", "html", StandardCharsets.UTF_8))
            .header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'").body(payments.receipt(u, branch.current(u), id));
    }

    @GetMapping("/api/patients/{patientId}/credit-notes")
    @Operation(operationId = "listPatientCreditNotes", summary = "The patient's credit notes at the working branch with what is left on each")
    List<CreditNoteBalance> creditNotes(@PathVariable UUID patientId) { CurrentUser u = user(); return payments.creditNotes(u, branch.current(u), patientId); }

    @PostMapping(value = "/api/bills/{id}/refunds", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "refundBill", summary = "Give cash back on a cancelled or overpaid bill (BILL_CANCEL)")
    Refund refundBill(@PathVariable UUID id, @Valid @RequestBody RefundInput in) { CurrentUser u = user(); return payments.refundBill(u, branch.current(u), id, in); }

    @PostMapping(value = "/api/credit-notes/{id}/refund", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "refundCreditNote", summary = "Give a credit note's money back in cash (BILL_CANCEL)")
    Refund refundNote(@PathVariable UUID id, @Valid @RequestBody RefundInput in) { CurrentUser u = user(); return payments.refundCreditNote(u, branch.current(u), id, in); }

    /** For development and demos only: the pretend gateway marks the order paid, as if the patient paid. */
    @PostMapping("/api/payments/{id}/fake-pay")
    @Operation(operationId = "fakePay", summary = "Pretend gateway only: mark a UPI payment's order as paid at the gateway (no money moves)")
    Payment fakePay(@PathVariable UUID id) {
        CurrentUser u = user();
        FakePaymentGateway g = fake.getIfAvailable();
        if (g == null) throw new UserError("not-available", "Only the pretend gateway can do this.");
        Payment p = payments.get(u, branch.current(u), id);
        if (p.gatewayOrderId() == null) throw new UserError("payment-not-found", "That is not a UPI payment.");
        g.pay(p.gatewayOrderId());
        return p;
    }

    @PostMapping(value = "/api/webhooks/payments", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "paymentWebhook", summary = "The gateway's payment webhook (signed); answers 200 when applied or not ours, 401 when the signature is wrong")
    ResponseEntity<Void> webhook(@RequestHeader(value = "x-webhook-timestamp", required = false) String ts,
                                 @RequestHeader(value = "x-webhook-signature", required = false) String sig, @RequestBody String raw) {
        var body = json.readTree(raw);
        return payments.webhook(ts, raw, sig, body) ? ResponseEntity.ok().build() : ResponseEntity.status(401).build();
    }
}
