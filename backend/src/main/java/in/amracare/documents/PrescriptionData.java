package in.amracare.documents;

import java.time.LocalDate;
import java.util.List;

/**
 * Everything printed on a prescription. Built by the OPD module from the signed consultation.
 * Medicine names are printed as written (generic names in capitals, as the National Medical Commission asks);
 * instructions (note) and advice are in the patient's language.
 */
public record PrescriptionData(
        String prescriptionNo, LocalDate date, String token,
        Hospital hospital, Doctor doctor, Patient patient,
        Vitals vitals, String complaints, String diagnosis, List<String> allergies,
        List<Item> items, List<String> advice, LocalDate followUp) {

    public record Hospital(String name, String address, String phone) {}
    public record Doctor(String name, String qualification, String registrationNo) {}
    /** sex: "M", "F" or "O". */
    public record Patient(String name, int ageYears, String sex, String mrn) {}
    /** Any value may be null when not measured. */
    public record Vitals(String bloodPressure, Integer pulse, Double weightKg, Double temperatureF) {}

    /**
     * One medicine. morning / noon / night are how many units at each time ("1", "½", "0").
     * timing: when relative to food. days: how long. note: extra instruction in the patient's language.
     */
    public record Item(String medicine, String strength, String form, String morning, String noon, String night,
                       Timing timing, int days, String note) {}

    public enum Timing { BEFORE_FOOD, AFTER_FOOD, EMPTY_STOMACH, BEDTIME, AS_NEEDED }

    public PrescriptionData {
        allergies = allergies == null ? List.of() : List.copyOf(allergies);
        items = items == null ? List.of() : List.copyOf(items);
        advice = advice == null ? List.of() : List.copyOf(advice);
        if (items.isEmpty()) throw new IllegalArgumentException("a prescription needs at least one medicine");
    }
}
