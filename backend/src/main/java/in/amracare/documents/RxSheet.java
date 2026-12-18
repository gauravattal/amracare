package in.amracare.documents;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Everything printed on a prescription, layout version 2 (DEV-032). Built by the clinical module from a signed
 * prescription version. Codes (sex, unit, frequency, timing, issue codes) are printed through the template's labels,
 * so the same data prints in English, Marathi or Hindi; free text (names, instructions, reasons, the doctor's note)
 * is printed as written. Times are India time.
 */
public record RxSheet(
        String rxNo, int version, String revisionReason, LocalDateTime careTime, LocalDateTime signedAt, Integer token,
        Hospital hospital, Doctor doctor, Patient patient, Vitals vitals,
        String complaints, String diagnosis, String advice, String followUp, List<String> allergies, List<Item> items) {

    public record Hospital(String name, String branch, String city) {}
    /** signedBy: the name of whoever signed this version (may differ from the session's doctor). */
    public record Doctor(String name, String qualification, String registrationNo, String signedBy) {}
    /** sex: "M", "F" or "O"; ageMonths null when unknown. */
    public record Patient(String name, Integer ageMonths, boolean ageEstimated, String sex, String mrn) {}
    /** Any value may be null when not measured. */
    public record Vitals(Integer systolic, Integer diastolic, Integer pulse, BigDecimal weightKg, BigDecimal temperatureC, Integer spo2) {
        public BigDecimal temperatureF() {
            return temperatureC == null ? null
                : temperatureC.multiply(BigDecimal.valueOf(9)).divide(BigDecimal.valueOf(5), 1, java.math.RoundingMode.HALF_UP).add(BigDecimal.valueOf(32));
        }
        public boolean any() { return systolic != null || pulse != null || weightKg != null || temperatureC != null || spo2 != null; }
    }

    /**
     * One medicine. unit, frequency and timing are the API codes (TABLET, TDS, AFTER_FOOD…); days null: until told.
     * overridden: codes of the safety stops the doctor overrode (ALLERGY_CLASS…), with the reason.
     */
    public record Item(String medicine, String strength, String form, String dose, String unit, String frequency, Integer days,
                       String timing, String instructions, List<String> overridden, String overrideReason) {
        public Item { overridden = overridden == null ? List.of() : List.copyOf(overridden); }
    }

    public RxSheet {
        allergies = allergies == null ? List.of() : List.copyOf(allergies);
        items = items == null ? List.of() : List.copyOf(items);
        if (items.isEmpty()) throw new IllegalArgumentException("a prescription needs at least one medicine");
    }

    /** "3 yrs" or "8 months" for the template. */
    public boolean ageInMonths() { return patient.ageMonths() != null && patient.ageMonths() < 24; }
    public Integer ageYears() { return patient.ageMonths() == null ? null : patient.ageMonths() / 12; }
}
