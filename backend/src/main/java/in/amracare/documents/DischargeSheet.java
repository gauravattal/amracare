package in.amracare.documents;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * DEV-059 data for the discharge documents (template {@code discharge}, handbook 9as). One template prints each kind
 * as its own document: the discharge summary, the declaration of discharge against medical advice, the absconding
 * report, the death summary and the cause-of-death details. {@code body} holds the signed summary's fields by name
 * (diagnosis, courseInHospital, …); the template prints those it knows, each escaped.
 */
public record DischargeSheet(Kind kind, String type, int version, Hospital hospital, Patient patient, Stay stay, Map<String, String> body,
                             Signer signer, LocalDateTime signedAt) {
    public enum Kind { SUMMARY, DAMA_DECLARATION, ABSCONDING_REPORT, DEATH_SUMMARY, CAUSE_OF_DEATH }
    public record Hospital(String name, String branch, String city) {}
    /** sex M/F/O; age as printed (e.g. "52 yrs"). */
    public record Patient(String name, String age, String sex, String mrn) {}
    public record Stay(String admissionNumber, LocalDateTime admittedAt, LocalDateTime dischargedAt, String ward, String bed, String doctor, int days) {}
    public record Signer(String name, String qualification, String registrationNo) {}
}
