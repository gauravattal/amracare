package in.amracare.identity;

import java.util.EnumSet;
import java.util.Set;
import static in.amracare.identity.Permission.*;

/**
 * Staff roles, named as in the Keycloak realm (lower case). A person can hold several.
 * Deliberate gaps: billing cannot read clinical notes; doctors cannot cancel bills;
 * only the owner approves payroll.
 */
public enum Role {
    RECEPTION(PATIENT_REGISTER, PATIENT_READ, QUEUE_MANAGE, SCHEDULE_READ, APPOINTMENT_MANAGE, LAB_RESULT_UPLOAD, BILL_CREATE, PAYMENT_COLLECT, ROSTER_VIEW),
    DOCTOR(PATIENT_READ, PATIENT_READ_CLINICAL, VITALS_WRITE, QUEUE_MANAGE, SCHEDULE_READ, APPOINTMENT_MANAGE, CONSULT_WRITE, PRESCRIPTION_WRITE, LAB_ORDER, DISCHARGE_SIGN, STOCK_READ, ROSTER_VIEW),
    NURSE(PATIENT_READ, PATIENT_READ_CLINICAL, SCHEDULE_READ, VITALS_WRITE, LAB_RESULT_UPLOAD, BED_MANAGE, STOCK_READ, ROSTER_VIEW),
    PHARMACIST(PATIENT_READ, DRUG_MANAGE, STOCK_READ, STOCK_ADJUST, DISPENSE, BILL_CREATE, PAYMENT_COLLECT, ROSTER_VIEW),
    BILLING(PATIENT_READ, BILL_CREATE, PAYMENT_COLLECT, BILL_DISCOUNT, CLAIM_MANAGE, ROSTER_VIEW, TALLY_EXPORT),
    ADMIN(PATIENT_READ, PATIENT_MERGE, SCHEDULE_READ, SCHEDULE_MANAGE, APPOINTMENT_MANAGE, SETTINGS_MANAGE, DRUG_MANAGE, LAB_MANAGE, REPORTS_VIEW, AUDIT_VIEW, STAFF_MANAGE, DEVICE_MANAGE, PRIVACY_MANAGE, PAYROLL_VIEW, BILL_CANCEL, CLAIM_MANAGE, BED_MANAGE, STOCK_READ, STOCK_APPROVE, PAYOUT_MANAGE, ROSTER_VIEW, ROSTER_MANAGE, TALLY_EXPORT),
    OWNER(PATIENT_READ, SCHEDULE_READ, SCHEDULE_MANAGE, SETTINGS_MANAGE, DRUG_MANAGE, LAB_MANAGE, REPORTS_VIEW, AUDIT_VIEW, STAFF_MANAGE, DEVICE_MANAGE, PRIVACY_MANAGE, SUPPORT_GRANT, DATA_EXPORT, PAYROLL_VIEW, PAYROLL_APPROVE, BILL_CANCEL, BILL_DISCOUNT, CLAIM_MANAGE, STOCK_READ, STOCK_APPROVE, PACKAGE_ABSORB, CLAIM_WRITE_OFF, PAYOUT_MANAGE, ROSTER_VIEW, ROSTER_MANAGE, TALLY_EXPORT),
    /** AmraCare's operations staff (Keycloak role "platform-ops"). Sees no patient data. */
    PLATFORM_OPS(OPS_MANAGE);

    private final Set<Permission> permissions;
    Role(Permission first, Permission... rest) { this.permissions = EnumSet.of(first, rest); }
    public Set<Permission> permissions() { return permissions; }

    /** The role's name in Keycloak and in tokens: lower case, "_" written as "-" (PLATFORM_OPS is "platform-ops"). */
    public String claimName() { return name().toLowerCase().replace('_', '-'); }

    /** Keycloak role name to Role; unknown names are ignored rather than trusted. */
    public static java.util.Optional<Role> fromClaim(String name) {
        for (Role r : values()) if (r.claimName().equals(name)) return java.util.Optional.of(r);
        return java.util.Optional.empty();
    }
}
