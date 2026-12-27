package in.amracare.documents;

import java.util.List;

/** DEV-096: the data of a lab report made from an analyser's result (template lab-report/v1). Strings as printed. */
public record LabReportSheet(Hospital hospital, Patient patient, String test, String sampleId, String analyser, String receivedAt, List<Row> rows,
                             boolean abnormal) {
    public record Hospital(String name, String branch, String city) {}
    public record Patient(String name, String mrn, String age, String sex) {}
    /** One measured value; flag H, L, A (abnormal) or empty. */
    public record Row(String code, String name, String value, String units, String range, String flag) {}
}
