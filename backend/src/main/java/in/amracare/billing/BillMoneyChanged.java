package in.amracare.billing;

import java.util.UUID;

/**
 * DEV-075: money on a final bill changed (an allocation to or from it, or a payer's settlement on its claim).
 * Published inside the transaction that changed it; payouts listen synchronously, so a payout line is written with the
 * money or not at all.
 */
public record BillMoneyChanged(UUID tenantId, UUID facilityId, UUID billId) {}
