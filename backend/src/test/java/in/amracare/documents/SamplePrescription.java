package in.amracare.documents;

import in.amracare.documents.PrescriptionData.*;
import java.time.LocalDate;
import java.util.List;

/** Sample data (invented people) for the approved-sample check and previews. */
final class SamplePrescription {
    private SamplePrescription() {}

    static PrescriptionData marathi() {
        return new PrescriptionData("RX1/2627/000042", LocalDate.of(2026, 12, 15), "11",
            new Hospital("साई क्लिनिक, अमरावती", "राजापेठ, अमरावती 444601", "0721 266 2233"),
            new Doctor("डॉ. राहुल वानखडे", "MBBS, MD (Medicine)", "MMC 2009/04/1234"),
            new Patient("सुनीता पाटील", 46, "F", "A-1042"),
            new Vitals("130/84", 88, 62.5, 100.4),
            "3 दिवसांपासून ताप, खोकला",
            "Acute bronchitis",
            List.of("Penicillin"),
            List.of(
                new Item("AZITHROMYCIN", "500 mg", "tablet", "1", "0", "0", Timing.AFTER_FOOD, 3, "रोज एकाच वेळी घ्या"),
                new Item("PARACETAMOL", "650 mg", "tablet", "1", "1", "1", Timing.AFTER_FOOD, 5, "ताप 100°F पेक्षा जास्त असल्यासच"),
                new Item("AMBROXOL", "30 mg / 5 ml", "syrup", "5 ml", "0", "5 ml", Timing.AFTER_FOOD, 5, null),
                new Item("PANTOPRAZOLE", "40 mg", "tablet", "1", "0", "0", Timing.EMPTY_STOMACH, 5, null)),
            List.of("दिवसातून दोनदा वाफ घ्या", "भरपूर पाणी प्या", "थंड पदार्थ टाळा"),
            LocalDate.of(2026, 12, 20));
    }
}
