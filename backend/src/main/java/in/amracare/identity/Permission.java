package in.amracare.identity;

/** Things a person can do. Checked on every API call; the menu in the apps follows the same list. */
public enum Permission {
    PATIENT_REGISTER, PATIENT_READ, PATIENT_READ_CLINICAL,
    /** Mark two records as the same person, and undo it (DEV-022, EC-02). */
    PATIENT_MERGE,
    QUEUE_MANAGE, CONSULT_WRITE, PRESCRIPTION_WRITE,
    /** See doctors and their OPD sessions (DEV-025). */
    SCHEDULE_READ,
    /** Add doctors, set their weekly timetable, leave and one-day changes (DEV-025). */
    SCHEDULE_MANAGE,
    /** Book, check in and cancel appointments; run the waitlist (DEV-026). */
    APPOINTMENT_MANAGE,
    /** Hospital settings, such as how patients without the app get messages (DEV-026A). */
    SETTINGS_MANAGE,
    /** Add and change medicines in the hospital's list (DEV-031). */
    DRUG_MANAGE,
    /** Order lab tests and investigations, cancel them, review results (DEV-033). */
    LAB_ORDER,
    /** Upload lab and investigation results (PDF or photo) for ordered tests (DEV-033). */
    LAB_RESULT_UPLOAD,
    /** Keep the hospital's list of lab tests and investigations (DEV-033). */
    LAB_MANAGE,
    VITALS_WRITE, BED_MANAGE, DISCHARGE_SIGN,
    STOCK_READ, STOCK_ADJUST, DISPENSE,
    /** Approve or reject stock write-offs and count differences (DEV-037, DEV-038). */
    STOCK_APPROVE,
    BILL_CREATE, PAYMENT_COLLECT, BILL_DISCOUNT, BILL_CANCEL,
    CLAIM_MANAGE, PAYROLL_VIEW, PAYROLL_APPROVE,
    REPORTS_VIEW, AUDIT_VIEW, STAFF_MANAGE,
    /** Register devices, revoke them and have their offline data wiped; require registered devices (DEV-046). */
    DEVICE_MANAGE,
    /** Privacy settings and notice; answer data-rights requests and grievances (DEV-045, DPDP Act). */
    PRIVACY_MANAGE,
    /** Let AmraCare support see the hospital for a limited time (DEV-048, EC-68): owners only. */
    SUPPORT_GRANT,
    /** DEV-049: bulk export of patient data (owners only; a reason, a watermark and an alert every time). */
    DATA_EXPORT,
    /** DEV-058 (EC-41): let the hospital absorb an in-patient charge outside the package (owners only, with a reason). */
    PACKAGE_ABSORB,
    /** DEV-073: approve writing off what a payer did not pay (owners; never the person who asked). */
    CLAIM_WRITE_OFF,
    /** DEV-075: keep the doctors' payout rules and see payout lines (admins and owners). Closing a payout month is PAYROLL_APPROVE. */
    PAYOUT_MANAGE,
    /** DEV-082: export bills, payments and purchases for Tally (admin, owner, billing). */
    TALLY_EXPORT,
    /** DEV-077: see the branch's duty roster and one's own duties; ask for and answer shift swaps (all hospital staff). */
    ROSTER_VIEW,
    /** DEV-077: plan the duty roster, keep the shifts and approve swaps (admins and owners). */
    ROSTER_MANAGE,
    /** AmraCare's own operations team: queues, dead letters, jobs. Not for hospital staff. */
    OPS_MANAGE
}
