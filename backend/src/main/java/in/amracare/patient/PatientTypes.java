package in.amracare.patient;

/** Values stored in the patient table (V8 CHECK constraints). */
public final class PatientTypes {
    private PatientTypes() {}

    public enum Sex { MALE, FEMALE, OTHER, UNKNOWN }

    /** Whose phone the number is (EC-01, EC-03): the patient's own, or a family member's. */
    public enum PhoneRelation { SELF, PARENT, SPOUSE, CHILD, RELATIVE, OTHER }

    public enum Language { en, mr, hi }
}
