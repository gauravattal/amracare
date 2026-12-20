package in.amracare.billing;

import java.util.UUID;

/** DEV-040: a bill was finalised and has its number. Payments (DEV-041) and reports listen. */
public record BillFinalised(UUID tenantId, UUID facilityId, UUID billId, String number, UUID patientId, long payablePaise) {}
