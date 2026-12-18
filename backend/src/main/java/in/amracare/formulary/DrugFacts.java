package in.amracare.formulary;

import in.amracare.formulary.DrugDtos.DoseUnit;
import in.amracare.formulary.DrugDtos.DrugForm;
import in.amracare.formulary.DrugDtos.Route;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** What prescription checks need to know about a drug (DEV-031). Ingredients and classes are lower case. */
public record DrugFacts(UUID id, String label, String genericName, String brandName, DrugForm form, String strength,
                        DoseUnit doseUnit, BigDecimal mgPerUnit, List<String> ingredients, List<String> classes,
                        BigDecimal childMgPerKgDayMin, BigDecimal childMgPerKgDayMax, BigDecimal adultMaxMgDay,
                        Route defaultRoute, boolean active) {

    /** mg of the first ingredient in a dose, or null when the drug's unit has no mg amount. */
    public BigDecimal doseMg(BigDecimal dose) {
        if (dose == null) return null;
        if (doseUnit == DoseUnit.MG) return dose;
        return mgPerUnit == null ? null : dose.multiply(mgPerUnit);
    }
}
