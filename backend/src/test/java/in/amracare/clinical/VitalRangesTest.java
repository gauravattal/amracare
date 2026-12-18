package in.amracare.clinical;

import in.amracare.clinical.VitalRanges.Level;
import in.amracare.clinical.VitalRanges.Reading;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** DEV-029: the default screening ranges, adults and children. */
class VitalRangesTest {
    static final Integer ADULT = 40 * 12;

    static Reading r(String temp, Integer pulse, Integer rr, Integer sys, Integer dia, Integer spo2, String kg, String cm,
                     Integer glucose, Boolean fasting, Integer pain) {
        return new Reading(temp == null ? null : new BigDecimal(temp), pulse, rr, sys, dia, spo2,
            kg == null ? null : new BigDecimal(kg), cm == null ? null : new BigDecimal(cm), glucose, fasting, pain);
    }
    static Level level(List<VitalRanges.Flag> f, String measure) {
        return f.stream().filter(x -> x.measure().equals(measure)).findFirst().orElseThrow().level();
    }

    @Test void aHealthyAdultHasNoFlags() {
        var f = VitalRanges.assess(r("36.8", 78, 16, 118, 76, 98, "62", "165", 110, false, 2), ADULT);
        assertThat(f).extracting(VitalRanges.Flag::level).containsOnly(Level.NORMAL);
        assertThat(f).extracting(VitalRanges.Flag::measure)
            .containsExactly("TEMPERATURE", "PULSE", "RESPIRATORY_RATE", "SYSTOLIC", "DIASTOLIC", "SPO2", "GLUCOSE", "PAIN", "BMI");
        assertThat(VitalRanges.worst(f)).isEqualTo(Level.NORMAL);
    }

    @Test void adultFeverOxygenAndPressure() {
        var f = VitalRanges.assess(r("38.6", 112, 24, 152, 96, 92, null, null, null, null, 8), ADULT);
        assertThat(level(f, "TEMPERATURE")).isEqualTo(Level.HIGH);
        assertThat(level(f, "PULSE")).isEqualTo(Level.HIGH);
        assertThat(level(f, "RESPIRATORY_RATE")).isEqualTo(Level.HIGH);
        assertThat(level(f, "SYSTOLIC")).isEqualTo(Level.HIGH);
        assertThat(level(f, "DIASTOLIC")).isEqualTo(Level.HIGH);
        assertThat(level(f, "SPO2")).isEqualTo(Level.LOW);
        assertThat(level(f, "PAIN")).isEqualTo(Level.HIGH);
        assertThat(VitalRanges.worst(f)).isEqualTo(Level.HIGH);
        var crit = VitalRanges.assess(r("40.3", null, null, 186, 122, 87, null, null, 45, false, null), ADULT);
        assertThat(level(crit, "TEMPERATURE")).isEqualTo(Level.CRITICAL_HIGH);
        assertThat(level(crit, "SYSTOLIC")).isEqualTo(Level.CRITICAL_HIGH);
        assertThat(level(crit, "DIASTOLIC")).isEqualTo(Level.CRITICAL_HIGH);
        assertThat(level(crit, "SPO2")).isEqualTo(Level.CRITICAL_LOW);
        assertThat(level(crit, "GLUCOSE")).isEqualTo(Level.CRITICAL_LOW);
        assertThat(VitalRanges.worst(crit)).isIn(Level.CRITICAL_HIGH, Level.CRITICAL_LOW);
        assertThat(level(VitalRanges.assess(r("34.5", null, null, null, null, null, null, null, null, null, null), ADULT), "TEMPERATURE"))
            .isEqualTo(Level.CRITICAL_LOW);
    }

    @Test void childrenHaveTheirOwnBands() {
        // a pulse of 150 is usual for a baby, high for a 4-year-old, and far too high for an adult
        assertThat(level(VitalRanges.assess(r(null, 150, 45, 72, 40, null, null, null, null, null, null), 6), "PULSE")).isEqualTo(Level.NORMAL);
        assertThat(level(VitalRanges.assess(r(null, 150, null, null, null, null, null, null, null, null, null), 48), "PULSE")).isEqualTo(Level.HIGH);
        assertThat(level(VitalRanges.assess(r(null, 150, null, null, null, null, null, null, null, null, null), ADULT), "PULSE")).isEqualTo(Level.CRITICAL_HIGH);
        // breathing 45 is usual at 6 months, critical at 8 years
        assertThat(level(VitalRanges.assess(r(null, null, 45, null, null, null, null, null, null, null, null), 6), "RESPIRATORY_RATE")).isEqualTo(Level.NORMAL);
        assertThat(level(VitalRanges.assess(r(null, null, 45, null, null, null, null, null, null, null, null), 96), "RESPIRATORY_RATE")).isEqualTo(Level.CRITICAL_HIGH);
        // low pressure for a 4-year-old is under 70 + 2 × 4 = 78; high pressure is not flagged under 13
        var child = VitalRanges.assess(r(null, null, null, 75, 40, null, "16", "102", null, null, null), 48);
        assertThat(level(child, "SYSTOLIC")).isEqualTo(Level.LOW);
        assertThat(child).extracting(VitalRanges.Flag::measure).doesNotContain("DIASTOLIC", "BMI");
        assertThat(level(VitalRanges.assess(r(null, null, null, 150, 95, null, null, null, null, null, null), 48), "SYSTOLIC")).isEqualTo(Level.NORMAL);
    }

    @Test void bmiUsesIndianCutOffsForAdultsOnly() {
        assertThat(VitalRanges.bmi(new BigDecimal("70"), new BigDecimal("170"))).isEqualByComparingTo("24.2");
        assertThat(level(VitalRanges.assess(r(null, null, null, null, null, null, "70", "170", null, null, null), ADULT), "BMI")).isEqualTo(Level.HIGH);
        assertThat(level(VitalRanges.assess(r(null, null, null, null, null, null, "45", "165", null, null, null), ADULT), "BMI")).isEqualTo(Level.LOW);
        assertThat(level(VitalRanges.assess(r(null, null, null, null, null, null, "58", "165", null, null, null), ADULT), "BMI")).isEqualTo(Level.NORMAL);
        assertThat(VitalRanges.bmi(null, new BigDecimal("170"))).isNull();
    }

    @Test void glucoseDependsOnFasting() {
        assertThat(level(VitalRanges.assess(r(null, null, null, null, null, null, null, null, 130, true, null), ADULT), "GLUCOSE")).isEqualTo(Level.HIGH);
        assertThat(level(VitalRanges.assess(r(null, null, null, null, null, null, null, null, 130, false, null), ADULT), "GLUCOSE")).isEqualTo(Level.NORMAL);
        assertThat(level(VitalRanges.assess(r(null, null, null, null, null, null, null, null, 420, false, null), ADULT), "GLUCOSE")).isEqualTo(Level.CRITICAL_HIGH);
    }

    @Test void unknownAgeUsesAdultRanges() {
        assertThat(level(VitalRanges.assess(r(null, 130, null, null, null, null, null, null, null, null, null), null), "PULSE")).isEqualTo(Level.HIGH);
    }
}
