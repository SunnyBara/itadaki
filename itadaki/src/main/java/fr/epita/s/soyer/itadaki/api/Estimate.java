package fr.epita.s.soyer.itadaki.api;

import java.util.List;
import fr.epita.s.soyer.itadaki.recipes.RecipeModels.*;
import fr.epita.s.soyer.itadaki.api.NutritionModels.*;

/** V2 : densité pour 100 g issue du catalogue. Les anciens JSON restent lisibles en LEGACY_PORTION. */
public record Estimate(String dishName,List<Ingredient> ingredients,Double proteinGrams,
    Double carbohydrateGrams,Double fatGrams,Double confidencePercent,String explanation,
    String basis,Double energyKcal,Reference reference,List<String> uncertainties,Double portionGrams,Draft recipeDraft,List<Observation> observations) {
    public static final String PER_100G="PER_100G";
    public Estimate {
        basis=basis==null ? "LEGACY_PORTION" : basis;
        ingredients=ingredients==null ? List.of() : List.copyOf(ingredients);
        uncertainties=uncertainties==null ? List.of() : List.copyOf(uncertainties);
        observations=observations==null ? List.of() : List.copyOf(observations);
    }
    public record Ingredient(String name,Double estimatedGrams) {}
    public static Estimate sourced(String name,List<String> visible,Reference reference,Nutrients value,
                                    List<String> uncertainty,String explanation,Double portion) {
        return new Estimate(name,visible.stream().map(s -> new Ingredient(s,null)).toList(),
            value==null ? null : value.proteinGrams(), value==null ? null : value.carbohydrateGrams(),
            value==null ? null : value.fatGrams(),null,explanation,PER_100G,
            value==null ? null : value.energyKcal(),reference,uncertainty,portion,null,List.of());
    }
    public Estimate withPortion(Double grams) {
        return new Estimate(dishName,ingredients,proteinGrams,carbohydrateGrams,fatGrams,confidencePercent,
            explanation,basis,energyKcal,reference,uncertainties,grams,recipeDraft,observations);
    }
    public Estimate withVisual(Draft draft,List<Observation> observed) {
        return new Estimate(dishName,ingredients,proteinGrams,carbohydrateGrams,fatGrams,confidencePercent,
            explanation,basis,energyKcal,reference,uncertainties,portionGrams,draft,observed);
    }
    public boolean per100g() { return PER_100G.equals(basis); }
    public Double calories() {
        if(per100g()) return energyKcal;
        return proteinGrams==null || carbohydrateGrams==null || fatGrams==null ? null :
            Math.round((4*proteinGrams+4*carbohydrateGrams+9*fatGrams)*10.0)/10.0;
    }
    public boolean counted() { return per100g() && reference!=null && portionGrams!=null && energyKcal!=null; }
    public double portionCalories() { return counted() ? energyKcal*portionGrams/100 : 0; }
    public double portionProtein() { return counted() ? proteinGrams*portionGrams/100 : 0; }
    public double portionCarbs() { return counted() ? carbohydrateGrams*portionGrams/100 : 0; }
    public double portionFat() { return counted() ? fatGrams*portionGrams/100 : 0; }
}
