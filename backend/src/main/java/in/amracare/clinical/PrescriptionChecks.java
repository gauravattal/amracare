package in.amracare.clinical;

import in.amracare.formulary.DrugFacts;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

/**
 * DEV-031 prescription safety checks, without Spring or a database (handbook 9n). For each line it returns what it
 * found, in a fixed order:
 * <ul>
 *   <li>EC-17 allergy: an ingredient or the generic or brand name matches a recorded allergy (ALLERGY_INGREDIENT),
 *       else a drug class does ("penicillin" allergy → amoxicillin, ALLERGY_CLASS). Both are hard stops.</li>
 *   <li>EC-18 dose: for a child (under 18) and a drug with a per-kg range, the total mg a day against the range times
 *       the weight: above is a hard stop (DOSE_ABOVE_RANGE), below a warning (DOSE_BELOW_RANGE, not for SOS or STAT);
 *       no recent weight is a warning (WEIGHT_MISSING). For anyone, more than the drug's most mg a day is a hard stop
 *       (DOSE_ABOVE_MAX).</li>
 *   <li>EC-20 duplicates: an ingredient already on an earlier line (DUPLICATE_IN_PRESCRIPTION) or in another
 *       prescription still being taken, from any doctor (DUPLICATE_ACTIVE). Warnings.</li>
 * </ul>
 * Doses are compared in mg of the drug's first ingredient; a dose in a unit without mg (ORS sachets, creams) is not
 * dose-checked.
 */
public final class PrescriptionChecks {
    private PrescriptionChecks() {}

    @Schema(name = "RxSeverity", description = "STOP needs a reason to override before signing; WARN is shown")
    public enum Severity { STOP, WARN }

    @Schema(name = "RxIssueCode")
    public enum Code { ALLERGY_INGREDIENT, ALLERGY_CLASS, DOSE_ABOVE_RANGE, DOSE_ABOVE_MAX, DOSE_BELOW_RANGE, WEIGHT_MISSING,
        DUPLICATE_IN_PRESCRIPTION, DUPLICATE_ACTIVE }

    @Schema(name = "RxIssue")
    public record Issue(
        @NotNull Code code, @NotNull Severity severity,
        @Schema(description = "The allergy (ALLERGY_*), or the other medicine (DUPLICATE_*)") String subject,
        @Schema(description = "DUPLICATE_ACTIVE: who prescribed the other medicine") String otherDoctor,
        @Schema(description = "DOSE_*: the prescribed total mg a day") BigDecimal dailyMg,
        @Schema(description = "DOSE_*: the limit passed (highest or lowest mg a day)") BigDecimal limitMg) {}

    /** How often; perDay is what the dose checks count (SOS: up to three times a day). */
    @Schema(name = "RxFrequency", description = "OD once a day, BD twice, TDS three times, QID four times, HS at bedtime, SOS when needed (up to 3 a day), STAT once now, WEEKLY once a week")
    public enum Frequency {
        OD(1), BD(2), TDS(3), QID(4), HS(1), SOS(3), STAT(1), WEEKLY(1.0 / 7);
        public final BigDecimal perDay;
        Frequency(double perDay) { this.perDay = BigDecimal.valueOf(perDay); }
    }

    public record Line(DrugFacts drug, BigDecimal dose, Frequency frequency) {}
    public record Active(String drugName, List<String> ingredients, String doctorName) {}
    public record PatientFacts(List<String> allergies, Integer ageMonths, BigDecimal weightKg) {}

    static final int ADULT_MONTHS = 18 * 12;

    public static List<List<Issue>> check(List<Line> lines, PatientFacts p, List<Active> others) {
        List<List<Issue>> out = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            Line l = lines.get(i);
            List<Issue> issues = new ArrayList<>();
            allergy(l.drug(), p.allergies()).ifPresent(issues::add);
            issues.addAll(dose(l, p));
            Set<String> mine = new HashSet<>(l.drug().ingredients());
            for (int j = 0; j < i; j++) {
                if (!Collections.disjoint(mine, lines.get(j).drug().ingredients())) {
                    issues.add(new Issue(Code.DUPLICATE_IN_PRESCRIPTION, Severity.WARN, lines.get(j).drug().label(), null, null, null));
                    break;
                }
            }
            for (Active a : others) {
                if (!Collections.disjoint(mine, a.ingredients()))
                    issues.add(new Issue(Code.DUPLICATE_ACTIVE, Severity.WARN, a.drugName(), a.doctorName(), null, null));
            }
            out.add(issues);
        }
        return out;
    }

    static Optional<Issue> allergy(DrugFacts d, List<String> allergies) {
        if (allergies == null) return Optional.empty();
        Set<String> names = new LinkedHashSet<>();
        d.ingredients().forEach(x -> names.add(norm(x)));
        names.add(norm(d.genericName()));
        if (d.brandName() != null) names.add(norm(d.brandName()));
        for (String a : allergies) {
            if (a == null || a.isBlank()) continue;
            String text = " " + norm(a) + " ";
            if (names.stream().anyMatch(n -> !n.isBlank() && text.contains(" " + n + " ")))
                return Optional.of(new Issue(Code.ALLERGY_INGREDIENT, Severity.STOP, a.strip(), null, null, null));
        }
        for (String a : allergies) {
            if (a == null || a.isBlank()) continue;
            String text = " " + norm(a) + " ";
            if (d.classes().stream().map(PrescriptionChecks::norm).anyMatch(c -> !c.isBlank() && text.contains(" " + c + " ")))
                return Optional.of(new Issue(Code.ALLERGY_CLASS, Severity.STOP, a.strip(), null, null, null));
        }
        return Optional.empty();
    }

    static List<Issue> dose(Line l, PatientFacts p) {
        List<Issue> out = new ArrayList<>();
        DrugFacts d = l.drug();
        BigDecimal doseMg = d.doseMg(l.dose());
        BigDecimal daily = doseMg == null ? null : doseMg.multiply(l.frequency().perDay);
        boolean child = p.ageMonths() != null && p.ageMonths() < ADULT_MONTHS;
        if (child && d.childMgPerKgDayMax() != null) {
            if (p.weightKg() == null) {
                out.add(new Issue(Code.WEIGHT_MISSING, Severity.WARN, null, null, null, null));
            } else if (daily != null) {
                BigDecimal max = d.childMgPerKgDayMax().multiply(p.weightKg()), min = d.childMgPerKgDayMin().multiply(p.weightKg());
                if (daily.compareTo(max) > 0) out.add(new Issue(Code.DOSE_ABOVE_RANGE, Severity.STOP, null, null, r(daily), r(max)));
                else if (daily.compareTo(min) < 0 && l.frequency() != Frequency.SOS && l.frequency() != Frequency.STAT)
                    out.add(new Issue(Code.DOSE_BELOW_RANGE, Severity.WARN, null, null, r(daily), r(min)));
            }
        }
        if (daily != null && d.adultMaxMgDay() != null && daily.compareTo(d.adultMaxMgDay()) > 0)
            out.add(new Issue(Code.DOSE_ABOVE_MAX, Severity.STOP, null, null, r(daily), r(d.adultMaxMgDay())));
        return out;
    }

    private static BigDecimal r(BigDecimal x) { return x.setScale(1, RoundingMode.HALF_UP).stripTrailingZeros(); }

    private static final Map<String, String> SAME = Map.ofEntries(
        Map.entry("sulfa", "sulfonamide"), Map.entry("sulpha", "sulfonamide"), Map.entry("sulphonamide", "sulfonamide"),
        Map.entry("amoxycillin", "amoxicillin"), Map.entry("acetaminophen", "paracetamol"), Map.entry("cephalosporins", "cephalosporin"),
        Map.entry("penicillins", "penicillin"), Map.entry("nsaids", "nsaid"), Map.entry("sulphamethoxazole", "sulfamethoxazole"),
        Map.entry("macrolides", "macrolide"), Map.entry("quinolone", "fluoroquinolone"), Map.entry("quinolones", "fluoroquinolone"),
        Map.entry("sulfonamides", "sulfonamide"), Map.entry("salicylates", "salicylate"), Map.entry("statins", "statin"),
        Map.entry("opioids", "opioid"), Map.entry("tetracyclines", "tetracycline"));

    /** Lower case, letters and digits only, words spelt the usual way ("sulpha" → "sulfonamide", "amoxycillin" → "amoxicillin"). */
    static String norm(String s) {
        if (s == null) return "";
        String[] words = s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").strip().split(" ");
        StringJoiner j = new StringJoiner(" ");
        for (String w : words) if (!w.isEmpty()) j.add(SAME.getOrDefault(w, w));
        return j.toString();
    }
}
