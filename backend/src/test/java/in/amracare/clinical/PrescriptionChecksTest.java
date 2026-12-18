package in.amracare.clinical;

import in.amracare.clinical.PrescriptionChecks.*;
import in.amracare.formulary.DrugDtos.DoseUnit;
import in.amracare.formulary.DrugDtos.DrugForm;
import in.amracare.formulary.DrugDtos.Route;
import in.amracare.formulary.DrugFacts;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** DEV-031 checks without a database: EC-17 allergies, EC-18 weight doses, EC-20 duplicates. */
class PrescriptionChecksTest {
    static DrugFacts drug(String generic, String brand, DoseUnit unit, String mgPerUnit, List<String> ingredients, List<String> classes,
                          String childMin, String childMax, String adultMax) {
        return new DrugFacts(UUID.randomUUID(), generic + " x", generic, brand, DrugForm.TABLET, "x", unit, dec(mgPerUnit), ingredients, classes,
            dec(childMin), dec(childMax), dec(adultMax), Route.ORAL, true);
    }
    static BigDecimal dec(String s) { return s == null ? null : new BigDecimal(s); }

    static final DrugFacts AMOX_SYRUP = drug("Amoxicillin", null, DoseUnit.ML, "50", List.of("amoxicillin"), List.of("penicillin", "beta-lactam"), "25", "90", "3000");
    static final DrugFacts AUGMENTIN = drug("Amoxicillin + Clavulanic acid", "Augmentin", DoseUnit.TABLET, "500", List.of("amoxicillin", "clavulanic acid"),
        List.of("penicillin", "beta-lactam"), "25", "45", null);
    static final DrugFacts PCM = drug("Paracetamol", "Dolo", DoseUnit.TABLET, "650", List.of("paracetamol"), List.of("analgesic"), "30", "75", "4000");
    static final DrugFacts PCM_SYRUP = drug("Paracetamol", null, DoseUnit.ML, "24", List.of("paracetamol"), List.of("analgesic"), "30", "75", "4000");
    static final DrugFacts SEPTRAN = drug("Cotrimoxazole", "Septran", DoseUnit.TABLET, "400", List.of("sulfamethoxazole", "trimethoprim"), List.of("sulfonamide"), null, null, null);
    static final DrugFacts CEFIXIME = drug("Cefixime", null, DoseUnit.TABLET, "200", List.of("cefixime"), List.of("cephalosporin", "beta-lactam"), null, null, null);
    static final DrugFacts ORS = drug("ORS", null, DoseUnit.SACHET, null, List.of("oral rehydration salts"), List.of(), null, null, null);

    static PatientFacts adult(String... allergies) { return new PatientFacts(List.of(allergies), 40 * 12, null); }
    static List<Issue> one(DrugFacts d, String dose, Frequency f, PatientFacts p) {
        return PrescriptionChecks.check(List.of(new Line(d, new BigDecimal(dose), f)), p, List.of()).getFirst();
    }
    static List<Code> codes(List<Issue> issues) { return issues.stream().map(Issue::code).toList(); }

    @Test void ec17AllergyToTheClassOrTheIngredientIsAHardStop() {
        var classHit = one(AMOX_SYRUP, "5", Frequency.TDS, adult("Penicillin - rash"));
        assertThat(classHit).singleElement().satisfies(i -> {
            assertThat(i.code()).isEqualTo(Code.ALLERGY_CLASS);
            assertThat(i.severity()).isEqualTo(Severity.STOP);
            assertThat(i.subject()).isEqualTo("Penicillin - rash");
        });
        assertThat(codes(one(AUGMENTIN, "1", Frequency.BD, adult("AMOXYCILLIN")))).containsExactly(Code.ALLERGY_INGREDIENT);
        assertThat(codes(one(AUGMENTIN, "1", Frequency.BD, adult("augmentin")))).as("brand name").containsExactly(Code.ALLERGY_INGREDIENT);
        assertThat(codes(one(SEPTRAN, "1", Frequency.BD, adult("Sulpha drugs")))).containsExactly(Code.ALLERGY_CLASS);
        assertThat(codes(one(PCM, "1", Frequency.TDS, adult("Acetaminophen")))).containsExactly(Code.ALLERGY_INGREDIENT);
        assertThat(one(CEFIXIME, "1", Frequency.BD, adult("Penicillin"))).as("no class in common: no stop").isEmpty();
        assertThat(one(PCM, "1", Frequency.TDS, adult("Peanuts", "Dust"))).isEmpty();
        assertThat(one(AMOX_SYRUP, "5", Frequency.TDS, adult("pen"))).as("a part of a word is not a match").isEmpty();
    }

    @Test void ec18AChildsDoseIsCheckedAgainstTheirWeight() {
        var child12kg = new PatientFacts(List.of(), 36, new BigDecimal("12"));
        assertThat(one(AMOX_SYRUP, "5", Frequency.TDS, child12kg)).as("750 mg/day for 12 kg: 62.5 mg/kg").isEmpty();
        var high = one(AMOX_SYRUP, "10", Frequency.TDS, child12kg);
        assertThat(high).singleElement().satisfies(i -> {
            assertThat(i.code()).isEqualTo(Code.DOSE_ABOVE_RANGE);
            assertThat(i.severity()).isEqualTo(Severity.STOP);
            assertThat(i.dailyMg()).isEqualByComparingTo("1500");
            assertThat(i.limitMg()).isEqualByComparingTo("1080");
        });
        var low = one(AMOX_SYRUP, "1", Frequency.BD, child12kg);
        assertThat(low).singleElement().satisfies(i -> {
            assertThat(i.code()).isEqualTo(Code.DOSE_BELOW_RANGE);
            assertThat(i.severity()).isEqualTo(Severity.WARN);
            assertThat(i.limitMg()).isEqualByComparingTo("300");
        });
        assertThat(one(PCM_SYRUP, "2", Frequency.SOS, child12kg)).as("a low SOS dose is not flagged").isEmpty();
        assertThat(codes(one(PCM_SYRUP, "5", Frequency.TDS, new PatientFacts(List.of(), 36, null)))).containsExactly(Code.WEIGHT_MISSING);
        assertThat(one(PCM, "1", Frequency.TDS, adult())).as("adults: no weight needed").isEmpty();
        assertThat(one(ORS, "1", Frequency.TDS, new PatientFacts(List.of(), 36, new BigDecimal("12")))).as("no mg, no range").isEmpty();
        // a 17-year-old of 70 kg: the per-kg range allows more than any adult may take; the adult limit still stops it
        var teen = one(PCM, "2", Frequency.QID, new PatientFacts(List.of(), 17 * 12, new BigDecimal("70")));
        assertThat(codes(teen)).containsExactly(Code.DOSE_ABOVE_MAX);
        assertThat(teen.getFirst().dailyMg()).isEqualByComparingTo("5200");
        assertThat(codes(one(PCM, "2", Frequency.QID, adult()))).containsExactly(Code.DOSE_ABOVE_MAX);
        assertThat(one(PCM, "1", Frequency.WEEKLY, adult())).isEmpty();
    }

    @Test void ec20TheSameIngredientTwiceIsAWarning() {
        var lines = List.of(new Line(AMOX_SYRUP, new BigDecimal("5"), Frequency.TDS), new Line(PCM_SYRUP, new BigDecimal("5"), Frequency.SOS),
            new Line(AUGMENTIN, new BigDecimal("1"), Frequency.BD));
        var others = List.of(new PrescriptionChecks.Active("Paracetamol (Dolo) 650 mg tablet", List.of("paracetamol"), "Dr. Kale"));
        var r = PrescriptionChecks.check(lines, adult(), others);
        assertThat(r.get(0)).isEmpty();
        assertThat(r.get(1)).singleElement().satisfies(i -> {
            assertThat(i.code()).isEqualTo(Code.DUPLICATE_ACTIVE);
            assertThat(i.otherDoctor()).isEqualTo("Dr. Kale");
        });
        assertThat(r.get(2)).singleElement().satisfies(i -> {
            assertThat(i.code()).isEqualTo(Code.DUPLICATE_IN_PRESCRIPTION);
            assertThat(i.subject()).isEqualTo(AMOX_SYRUP.label());
        });
    }

    @Test void spellingsAreBroughtTogether() {
        assertThat(PrescriptionChecks.norm("  Sulpha-Drugs ")).isEqualTo("sulfonamide drugs");
        assertThat(PrescriptionChecks.norm("Beta-lactam")).isEqualTo("beta lactam");
    }
}
