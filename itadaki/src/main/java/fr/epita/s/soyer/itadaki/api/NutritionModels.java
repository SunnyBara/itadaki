package fr.epita.s.soyer.itadaki.api;

import java.util.List;
import java.time.Instant;
import fr.epita.s.soyer.itadaki.recipes.RecipeModels.Provenance;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

public final class NutritionModels {
    private NutritionModels() {}
    public record Nutrients(double energyKcal, double proteinGrams, double carbohydrateGrams, double fatGrams) {
        public Nutrients scale(double factor) { return new Nutrients(energyKcal*factor,proteinGrams*factor,carbohydrateGrams*factor,fatGrams*factor); }
        public Nutrients plus(Nutrients other) { return new Nutrients(energyKcal+other.energyKcal,proteinGrams+other.proteinGrams,carbohydrateGrams+other.carbohydrateGrams,fatGrams+other.fatGrams); }
    }
    public record FoodView(String id,String name,String englishName,String groupCode,
        Double energyKcal,Double proteinGrams,Double carbohydrateGrams,Double fatGrams,
        String sourceName,String sourceVersion,String sourceUrl,String notes) {
        public boolean nutritionAvailable() { return energyKcal!=null && proteinGrams!=null && carbohydrateGrams!=null && fatGrams!=null; }
        public Nutrients nutrients() { return nutritionAvailable() ? new Nutrients(energyKcal,proteinGrams,carbohydrateGrams,fatGrams) : null; }
    }
    public record RecipeComponent(String foodId,String foodName,double grams,Nutrients per100g,String sourceUrl,String notes,Integer unitCount) {}
    public record Reference(String type,String id,String label,String sourceName,String sourceVersion,
        String sourceUrl,List<RecipeComponent> components,Double preparedWeightGrams,String notes,Provenance provenance,Double servings) {}
    public record Candidate(String id,String label,String type,Nutrients per100g,String sourceName,
        String sourceVersion,String sourceUrl,String notes) {}
    public record RecipeDetails(String id,String name,Nutrients per100g,Reference reference,long useCount,Instant lastUsedAt) {}
    public record RecipeLine(@NotBlank @Size(max=80) String foodId,
        @NotNull @DecimalMin("0.1") @DecimalMax("100000") Double grams,@Min(1) @Max(1000) Integer unitCount) {}
    public record RecipeRequest(@NotBlank @Size(max=160) String name,
        @NotEmpty @Size(max=40) List<@NotNull @Valid RecipeLine> ingredients,
        @NotNull @DecimalMin("1") @DecimalMax("100000") Double preparedWeightGrams,
        @Size(max=2000) String notes,@Valid Provenance provenance,@DecimalMin("0.1") @DecimalMax("1000") Double servings) {}
    public record ReferenceRequest(@NotBlank @Size(max=80) String referenceId) {}
    public record PortionRequest(@DecimalMin("0.1") @DecimalMax("10000") Double grams) {}
}
