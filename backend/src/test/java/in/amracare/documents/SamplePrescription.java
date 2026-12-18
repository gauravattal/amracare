package in.amracare.documents;

import in.amracare.documents.PrescriptionData.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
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

    /** DEV-032 layout version 2: a revised prescription with an allergy override, signed the next morning. */
    static RxSheet marathiV2() {
        return new RxSheet("RX-261215-3F9A2C", 2, "ताप कमी झाला नाही, औषध बदलले", LocalDateTime.of(2026, 12, 15, 10, 5),
            LocalDateTime.of(2026, 12, 16, 9, 40), 11,
            new RxSheet.Hospital("साई क्लिनिक", "मुख्य रुग्णालय, राजापेठ", "अमरावती"),
            new RxSheet.Doctor("डॉ. राहुल वानखडे", "MBBS, MD (Medicine)", "MMC 2009/04/1234", "डॉ. राहुल वानखडे"),
            new RxSheet.Patient("आरव पाटील", 40, false, "M", "SSH1/2627/000042"),
            new RxSheet.Vitals(null, null, 118, new BigDecimal("14.50"), new BigDecimal("38.9"), 96),
            "3 दिवसांपासून ताप, खोकला", "Acute otitis media", "भरपूर पाणी द्या. ताप 102°F पेक्षा जास्त झाल्यास लगेच या.", "5 दिवसांनी",
            List.of("Penicillin"),
            List.of(
                new RxSheet.Item("Amoxicillin + Clavulanic acid", "200 mg + 28.5 mg/5 ml", "SYRUP", "5", "ML", "BD", 7, "AFTER_FOOD",
                    "बाटली हलवून घ्या", List.of("ALLERGY_CLASS"), "मागील वर्षी कोणताही त्रास झाला नाही"),
                new RxSheet.Item("Paracetamol", "250 mg/5 ml", "SYRUP", "5", "ML", "SOS", 3, "ANY", null, List.of(), null),
                new RxSheet.Item("Cetirizine", "5 mg/5 ml", "SYRUP", "2.5", "ML", "HS", null, "ANY", null, List.of(), null)));
    }
}
