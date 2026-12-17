package in.amracare.patient;

/** Values stored in the patient table (V8 CHECK constraints). */
public final class PatientTypes {
    private PatientTypes() {}

    public enum Sex { MALE, FEMALE, OTHER, UNKNOWN }

    /** Whose phone the number is (EC-01, EC-03): the patient's own, or a family member's. */
    public enum PhoneRelation { SELF, PARENT, SPOUSE, CHILD, RELATIVE, OTHER }

    public enum Language { en, mr, hi }

    /** "<person> is the patient's <relation>" (V9 patient_link). */
    public enum Relation {
        MOTHER, FATHER, PARENT, SPOUSE, CHILD, SIBLING, GRANDPARENT, GRANDCHILD, LEGAL_GUARDIAN, CAREGIVER, RELATIVE, OTHER;

        /** The same link read from the other person's record: my mother's record sees me as her CHILD. */
        public Relation inverse() {
            return switch (this) {
                case MOTHER, FATHER, PARENT -> CHILD;
                case CHILD -> PARENT;
                case GRANDPARENT -> GRANDCHILD;
                case GRANDCHILD -> GRANDPARENT;
                case SPOUSE, SIBLING, RELATIVE -> this;
                case LEGAL_GUARDIAN, CAREGIVER, OTHER -> OTHER;
            };
        }
    }

    /** How a guardian gave consent (DPDP Act s.9 with Rules 10, 11). */
    public enum ConsentMethod { SIGNED_FORM, VERBAL_WITNESSED }

    /** Why the patient app shows a record: the phone is the patient's own, or a linked guardian's (EC-07). */
    public enum AppAccess { SELF, GUARDIAN }
}
