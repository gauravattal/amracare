package in.amracare.patientapp;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** DEV-090 patient app (handbook 9bg). Money as rupee strings. */
public final class AppDtos {
    private AppDtos() {}

    @Schema(name = "AppVisit", description = "An OPD visit; diagnosis from the doctor's signed note")
    public record Visit(@NotNull UUID id, @NotNull String hospital, @NotNull String branch, String doctorName, @NotNull Instant at, String diagnosis,
                        @NotNull Boolean prescription, @NotNull Integer tests) {}

    @Schema(name = "AppNote", description = "What the doctor signed, for the patient: complaint, diagnosis, advice and follow-up")
    public record Note(String complaint, String diagnosis, String advice, String followUp, @NotNull Instant signedAt, @NotNull String signedBy) {}

    @Schema(name = "AppMedicine")
    public record Medicine(@NotNull String name, String strength, String form, BigDecimal dose, String doseUnit, String frequency, Integer days, String timing,
                           String instructions) {}

    @Schema(name = "AppPrescription", description = "The prescription in force; pdfReady once its PDF is made")
    public record Prescription(@NotNull UUID id, @NotNull Integer version, @NotNull Instant signedAt, @NotNull String doctor, @NotNull List<Medicine> medicines,
                               @NotNull Boolean pdfReady) {}

    @Schema(name = "AppLabState", description = "WAITING for the result; WITH_DOCTOR: the result is in, the doctor has not seen it yet; READY: seen by the doctor, the report can be opened; CANCELLED")
    public enum LabState { WAITING, WITH_DOCTOR, READY, CANCELLED }

    @Schema(name = "AppLabTest")
    public record LabTest(@NotNull UUID id, @NotNull String name, @NotNull LabState state, UUID resultId, String summary, Boolean abnormal, LocalDate reportedOn,
                          String doctorComment) {}

    @Schema(name = "AppVitals")
    public record Vitals(@NotNull Instant at, Integer systolic, Integer diastolic, Integer pulse, Integer spo2, BigDecimal temperatureC, BigDecimal weightKg,
                         Integer glucoseMgDl) {}

    @Schema(name = "AppVisitDetail")
    public record VisitDetail(@NotNull Visit visit, Note note, Prescription prescription, @NotNull List<LabTest> tests, @NotNull List<Vitals> vitals) {}

    @Schema(name = "AppBill", description = "A final or cancelled bill; due is what is left to pay")
    public record Bill(@NotNull UUID id, @NotNull String number, @NotNull String status, @NotNull Instant finalisedAt, @NotNull String where, @NotNull String payable,
                       @NotNull String credited, @NotNull String paid, @NotNull String due, @NotNull Boolean upiWaiting) {}

    @Schema(name = "AppBillLine")
    public record BillLine(@NotNull String description, @NotNull Integer qty, @NotNull String amount) {}

    @Schema(name = "AppBillPayment")
    public record BillPayment(String receipt, @NotNull String method, @NotNull String amount, Instant paidAt, @NotNull String status) {}

    @Schema(name = "AppBillDetail")
    public record BillDetail(@NotNull Bill bill, @NotNull List<BillLine> lines, @NotNull List<BillPayment> payments) {}

    @Schema(name = "AppUpiPayment", description = "Open upiLink with a UPI app (GPay, PhonePe, BHIM…); the bill shows paid once the bank confirms")
    public record UpiPayment(@NotNull UUID paymentId, @NotNull String amount, String upiLink, String qrImage) {}

    @Schema(name = "AppRecordAccess", description = "Someone at the hospital opened part of the record (EC-09): who, their role, where and when; repeated opens within an hour are counted together")
    public record Access(@NotNull Instant at, @NotNull String name, @NotNull List<String> roles, String branch, @NotNull String what, @NotNull Integer times) {}
}
