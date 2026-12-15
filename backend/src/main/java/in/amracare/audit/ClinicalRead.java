package in.amracare.audit;

import java.lang.annotation.*;

/**
 * Put on any service method that returns a patient's clinical data (notes, prescriptions, results, summaries).
 * Every successful call writes one access_log row. The method must have a parameter annotated @PatientId
 * (a java.util.UUID) and may have one annotated @FacilityId.
 *
 *   @ClinicalRead(resource = "consultation", purpose = "treatment")
 *   public Consultation open(@PatientId UUID patient, @FacilityId UUID facility, UUID consultationId) { ... }
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface ClinicalRead {
    String resource();
    String purpose() default "treatment";

    @Target(ElementType.PARAMETER) @Retention(RetentionPolicy.RUNTIME) @interface PatientId {}
    @Target(ElementType.PARAMETER) @Retention(RetentionPolicy.RUNTIME) @interface FacilityId {}
}
