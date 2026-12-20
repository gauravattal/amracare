package in.amracare.billing;

import java.util.UUID;

/** DEV-041: money was received against a bill (a receipt was made). Reports and payouts will listen. */
public record PaymentReceived(UUID tenantId, UUID facilityId, UUID billId, UUID paymentId, String receiptNumber, long amountPaise, String method) {}
