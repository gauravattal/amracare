package in.amracare.billing;

import in.amracare.api.Idempotent;
import in.amracare.billing.AccountDtos.*;
import in.amracare.billing.PaymentDtos.*;
import in.amracare.identity.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

/** DEV-042: patient accounts and advances (EC-39), bill credit notes (EC-40, EC-43) and refunds (EC-42). The services check permissions. */
@RestController
@Tag(name = "accounts", description = "Patient balances, advances, credit notes on bills and refunds")
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
class AccountController {
    private final Payments payments;
    private final CreditNotes creditNotes;
    private final Refunds refunds;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    AccountController(Payments payments, CreditNotes creditNotes, Refunds refunds, CurrentUserProvider users, WorkingBranch branch) {
        this.payments = payments; this.creditNotes = creditNotes; this.refunds = refunds; this.users = users; this.branch = branch;
    }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    private static ResponseEntity<String> page(String html) {
        return ResponseEntity.ok().contentType(new MediaType("text", "html", StandardCharsets.UTF_8))
            .header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'").body(html);
    }

    // ---------------------------------------------------------------- patient account

    @GetMapping("/api/patients/{patientId}/account")
    @Operation(operationId = "getPatientAccount", summary = "EC-39: the patient's balance at the branch, open bills, payments, refunds and refund requests")
    PatientAccount account(@PathVariable UUID patientId) { CurrentUser u = user(); return payments.patientAccount(u, branch.current(u), patientId); }

    @PostMapping(value = "/api/patients/{patientId}/advances/cash", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "advanceCash", summary = "Take an advance in cash (PAYMENT_COLLECT); it goes to the patient's balance with a receipt")
    Payment advanceCash(@PathVariable UUID patientId, @Valid @RequestBody CashOrCard in) { CurrentUser u = user(); return payments.advanceCash(u, branch.current(u), patientId, in); }

    @PostMapping(value = "/api/patients/{patientId}/advances/card", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "advanceCard", summary = "Take an advance by card machine (approval number needed)")
    Payment advanceCard(@PathVariable UUID patientId, @Valid @RequestBody CashOrCard in) { CurrentUser u = user(); return payments.advanceCard(u, branch.current(u), patientId, in); }

    @PostMapping(value = "/api/patients/{patientId}/advances/upi", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "advanceUpi", summary = "Take an advance by UPI through the gateway (waits until paid)")
    UpiPayment advanceUpi(@PathVariable UUID patientId, @Valid @RequestBody UpiStart in) { CurrentUser u = user(); return payments.advanceUpi(u, branch.current(u), patientId, in); }

    @PostMapping("/api/patients/{patientId}/settle")
    @Idempotent
    @Operation(operationId = "settlePatientBills", summary = "EC-39: use the patient's balance on their open bills, oldest first")
    Settled settle(@PathVariable UUID patientId) { CurrentUser u = user(); return payments.settle(u, branch.current(u), patientId); }

    @PostMapping(value = "/api/bills/{id}/payments/balance", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "payFromBalance", summary = "EC-39: pay the bill from the patient's balance (an amount, or as much as possible)")
    Account fromBalance(@PathVariable UUID id, @Valid @RequestBody UseBalance in) { CurrentUser u = user(); return payments.useBalance(u, branch.current(u), id, in); }

    // ---------------------------------------------------------------- credit notes on bills

    @PostMapping(value = "/api/bills/{id}/credit-notes", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "requestBillCreditNote", summary = "EC-40: ask for a discount on a final bill as a credit note; someone else approves")
    BillCreditNote requestCredit(@PathVariable UUID id, @Valid @RequestBody CreditNoteRequest in) { CurrentUser u = user(); return creditNotes.request(u, branch.current(u), id, in); }

    @GetMapping("/api/bill-credit-notes")
    @Operation(operationId = "listWaitingBillCreditNotes", summary = "Credit notes on bills waiting for approval at the branch")
    List<BillCreditNote> waiting() { CurrentUser u = user(); return creditNotes.waiting(u, branch.current(u)); }

    @PostMapping(value = "/api/bill-credit-notes/{id}/approve", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "approveBillCreditNote", summary = "Approve a credit note (BILL_DISCOUNT, not the person who asked); money paid beyond the new net goes to the balance")
    BillCreditNote approveCredit(@PathVariable UUID id, @Valid @RequestBody Decision in) { CurrentUser u = user(); return creditNotes.approve(u, branch.current(u), id, in); }

    @PostMapping(value = "/api/bill-credit-notes/{id}/reject", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "rejectBillCreditNote", summary = "Reject a credit note (BILL_DISCOUNT, not the person who asked)")
    BillCreditNote rejectCredit(@PathVariable UUID id, @Valid @RequestBody Decision in) { CurrentUser u = user(); return creditNotes.reject(u, branch.current(u), id, in); }

    @GetMapping(value = "/api/bill-credit-notes/{id}/print", produces = MediaType.TEXT_HTML_VALUE)
    @Operation(operationId = "printBillCreditNote", summary = "An approved credit note as a page to print, with its GST by rate")
    ResponseEntity<String> printCredit(@PathVariable UUID id) { CurrentUser u = user(); return page(creditNotes.print(u, branch.current(u), id)); }

    // ---------------------------------------------------------------- refunds

    @PostMapping(value = "/api/patients/{patientId}/refunds", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "refundPatientCash", summary = "EC-42: give back the patient's balance in cash, up to the branch's limit (BILL_CANCEL)")
    Refund refundCash(@PathVariable UUID patientId, @Valid @RequestBody CashRefund in) { CurrentUser u = user(); return refunds.cash(u, branch.current(u), patientId, in); }

    @PostMapping(value = "/api/patients/{patientId}/refund-requests", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "requestBankRefund", summary = "EC-42: ask to give the balance back by bank transfer; someone else approves")
    RefundRequest requestRefund(@PathVariable UUID patientId, @Valid @RequestBody RefundRequestInput in) { CurrentUser u = user(); return refunds.request(u, branch.current(u), patientId, in); }

    @GetMapping("/api/refund-requests")
    @Operation(operationId = "listRefundRequests", summary = "Bank-transfer refund requests at the branch: OPEN (default), REQUESTED, APPROVED, REJECTED or PAID")
    List<RefundRequest> requests(@RequestParam(required = false) String status) { CurrentUser u = user(); return refunds.requests(u, branch.current(u), status); }

    @PostMapping(value = "/api/refund-requests/{id}/approve", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "approveRefundRequest", summary = "Approve a bank-transfer refund (BILL_CANCEL, not the person who asked)")
    RefundRequest approveRefund(@PathVariable UUID id, @Valid @RequestBody Decision in) { CurrentUser u = user(); return refunds.approve(u, branch.current(u), id, in); }

    @PostMapping(value = "/api/refund-requests/{id}/reject", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "rejectRefundRequest", summary = "Reject a bank-transfer refund; the money goes back to the balance")
    RefundRequest rejectRefund(@PathVariable UUID id, @Valid @RequestBody Decision in) { CurrentUser u = user(); return refunds.reject(u, branch.current(u), id, in); }

    @PostMapping(value = "/api/refund-requests/{id}/transferred", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "markRefundTransferred", summary = "The bank transfer is done: record its reference and the numbered refund")
    RefundRequest transferred(@PathVariable UUID id, @Valid @RequestBody Transferred in) { CurrentUser u = user(); return refunds.transferred(u, branch.current(u), id, in); }

    @GetMapping(value = "/api/refunds/{id}/voucher", produces = MediaType.TEXT_HTML_VALUE)
    @Operation(operationId = "printRefundVoucher", summary = "EC-42: a refund voucher with lines for the patient's and the cashier's signatures")
    ResponseEntity<String> voucher(@PathVariable UUID id) { CurrentUser u = user(); return page(refunds.voucher(u, branch.current(u), id)); }

    @GetMapping("/api/billing/settings")
    @Operation(operationId = "getBillingSettings", summary = "The branch's billing settings (cash refund limit)")
    BillingSettings settings() { CurrentUser u = user(); return refunds.settings(u, branch.current(u)); }

    @PutMapping(value = "/api/billing/settings", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "saveBillingSettings", summary = "Change the branch's cash refund limit (SETTINGS_MANAGE)")
    BillingSettings saveSettings(@Valid @RequestBody BillingSettings in) { CurrentUser u = user(); return refunds.saveSettings(u, branch.current(u), in); }
}
