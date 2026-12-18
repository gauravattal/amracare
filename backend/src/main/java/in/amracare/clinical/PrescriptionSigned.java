package in.amracare.clinical;

import java.util.UUID;

/**
 * DEV-031 event: a prescription was signed. {@code revision} is true when it replaces an earlier signed version (EC-19):
 * the pharmacy must check again whatever it has started to dispense. Published in the signing transaction.
 */
public record PrescriptionSigned(UUID tenantId, UUID prescriptionId, UUID encounterId, UUID patientId, UUID facilityId,
                                 int version, boolean revision) {}
