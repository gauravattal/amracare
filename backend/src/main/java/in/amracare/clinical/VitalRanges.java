package in.amracare.clinical;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

/**
 * DEV-029: when a vital sign is outside the usual range for the patient's age (handbook 9l). Pure rules, no database.
 * These are AmraCare's default screening ranges, written from common Indian and paediatric (PALS-style) reference
 * tables; they flag values for the doctor's attention and never decide anything. A hospital's doctors should review
 * them before go-live.
 *
 * Age bands for pulse and breathing: under 1 year, 1–2, 3–5, 6–12, 13 and over. Blood pressure: adult thresholds from 13;
 * for children only low pressure is flagged (systolic under 70 + 2 × age in years, 1–10; under 70 below 1; under 90 from
 * 11). BMI (18 and over) uses the Asia-Pacific cut-offs India uses: under 18.5 low, 23 and over high (overweight),
 * 25 and over high (obese).
 */
public final class VitalRanges {
    private VitalRanges() {}

    @Schema(name = "VitalLevel")
    public enum Level { NORMAL, LOW, HIGH, CRITICAL_LOW, CRITICAL_HIGH }

    /** One flagged value. measure: TEMPERATURE, PULSE, RESPIRATORY_RATE, SYSTOLIC, DIASTOLIC, SPO2, GLUCOSE, PAIN, BMI. */
    @Schema(name = "VitalFlag")
    public record Flag(@Schema(requiredMode = REQUIRED) String measure, @Schema(requiredMode = REQUIRED) String value,
                       @Schema(requiredMode = REQUIRED) Level level, @Schema(requiredMode = REQUIRED, description = "The usual range") String usual) {}

    /** The values as recorded (null = not taken). Age in whole months; null when unknown (adult ranges are used). */
    public record Reading(BigDecimal temperatureC, Integer pulse, Integer respiratoryRate, Integer systolic, Integer diastolic,
                          Integer spo2, BigDecimal weightKg, BigDecimal heightCm, Integer glucoseMgDl, Boolean glucoseFasting,
                          Integer painScore) {}

    /** Every value taken, with its level (NORMAL included), in a fixed order. */
    public static List<Flag> assess(Reading r, Integer ageMonths) {
        List<Flag> out = new ArrayList<>();
        int years = ageMonths == null ? 30 : ageMonths / 12;
        boolean infant = ageMonths != null && ageMonths < 12;

        if (r.temperatureC() != null) {
            double t = r.temperatureC().doubleValue();
            Level l = t >= 40.0 ? Level.CRITICAL_HIGH : t >= 38.0 ? Level.HIGH : t < 35.0 ? Level.CRITICAL_LOW : t < 36.0 ? Level.LOW : Level.NORMAL;
            add(out, "TEMPERATURE", r.temperatureC().setScale(1, RoundingMode.HALF_UP) + " °C", l, "36.0–37.9 °C");
        }
        if (r.pulse() != null) {
            int[] b = infant ? new int[]{100, 160} : years <= 2 ? new int[]{90, 150} : years <= 5 ? new int[]{80, 140}
                : years <= 12 ? new int[]{70, 120} : new int[]{60, 100};
            int p = r.pulse();
            Level l = p < b[0] - 20 ? Level.CRITICAL_LOW : p < b[0] ? Level.LOW : p > b[1] + 30 ? Level.CRITICAL_HIGH : p > b[1] ? Level.HIGH : Level.NORMAL;
            add(out, "PULSE", p + " /min", l, b[0] + "–" + b[1] + " /min");
        }
        if (r.respiratoryRate() != null) {
            int[] b = infant ? new int[]{30, 60} : years <= 2 ? new int[]{24, 40} : years <= 5 ? new int[]{22, 34}
                : years <= 12 ? new int[]{18, 30} : new int[]{12, 20};
            int v = r.respiratoryRate();
            Level l = v < b[0] - 4 ? Level.CRITICAL_LOW : v < b[0] ? Level.LOW : v > b[1] + 10 ? Level.CRITICAL_HIGH : v > b[1] ? Level.HIGH : Level.NORMAL;
            add(out, "RESPIRATORY_RATE", v + " /min", l, b[0] + "–" + b[1] + " /min");
        }
        if (r.systolic() != null) {
            int s = r.systolic();
            if (years >= 13) {
                Level l = s >= 180 ? Level.CRITICAL_HIGH : s >= 140 ? Level.HIGH : s < 80 ? Level.CRITICAL_LOW : s < 90 ? Level.LOW : Level.NORMAL;
                add(out, "SYSTOLIC", s + " mmHg", l, "90–139 mmHg");
            } else {
                int low = infant ? 70 : years <= 10 ? 70 + 2 * years : 90;
                Level l = s < low - 10 ? Level.CRITICAL_LOW : s < low ? Level.LOW : Level.NORMAL;
                add(out, "SYSTOLIC", s + " mmHg", l, low + " mmHg or more");
            }
        }
        if (r.diastolic() != null && years >= 13) {
            int d = r.diastolic();
            Level l = d >= 120 ? Level.CRITICAL_HIGH : d >= 90 ? Level.HIGH : d < 50 ? Level.LOW : Level.NORMAL;
            add(out, "DIASTOLIC", d + " mmHg", l, "50–89 mmHg");
        }
        if (r.spo2() != null) {
            int o = r.spo2();
            Level l = o < 90 ? Level.CRITICAL_LOW : o < 94 ? Level.LOW : Level.NORMAL;
            add(out, "SPO2", o + " %", l, "94–100 %");
        }
        if (r.glucoseMgDl() != null) {
            int g = r.glucoseMgDl();
            boolean fasting = Boolean.TRUE.equals(r.glucoseFasting());
            int high = fasting ? 126 : 200;
            Level l = g < 54 ? Level.CRITICAL_LOW : g < 70 ? Level.LOW : g >= 400 ? Level.CRITICAL_HIGH : g >= high ? Level.HIGH : Level.NORMAL;
            add(out, "GLUCOSE", g + " mg/dL" + (fasting ? " (fasting)" : ""), l, "70–" + (high - 1) + " mg/dL" + (fasting ? " fasting" : ""));
        }
        if (r.painScore() != null) {
            int p = r.painScore();
            add(out, "PAIN", p + "/10", p >= 7 ? Level.HIGH : Level.NORMAL, "0–6");
        }
        BigDecimal bmi = bmi(r.weightKg(), r.heightCm());
        if (bmi != null && years >= 18) {
            double b = bmi.doubleValue();
            add(out, "BMI", bmi.toPlainString(), b < 18.5 ? Level.LOW : b >= 23.0 ? Level.HIGH : Level.NORMAL, "18.5–22.9");
        }
        return out;
    }

    /** kg / m², one decimal; null without both. */
    public static BigDecimal bmi(BigDecimal weightKg, BigDecimal heightCm) {
        if (weightKg == null || heightCm == null || heightCm.signum() <= 0) return null;
        BigDecimal m = heightCm.divide(BigDecimal.valueOf(100), 4, RoundingMode.HALF_UP);
        return weightKg.divide(m.multiply(m), 1, RoundingMode.HALF_UP);
    }

    /** Most serious first: critical, then low or high. */
    public static Level worst(List<Flag> flags) {
        Level w = Level.NORMAL;
        for (Flag f : flags) {
            if (f.level() == Level.CRITICAL_LOW || f.level() == Level.CRITICAL_HIGH) return f.level();
            if (f.level() != Level.NORMAL) w = f.level();
        }
        return w;
    }

    private static void add(List<Flag> out, String measure, String value, Level level, String usual) {
        out.add(new Flag(measure, value, level, usual));
    }
}
