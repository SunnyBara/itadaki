package fr.epita.s.soyer.itadaki.recipes;

import java.util.List;
import java.time.Instant;
import jakarta.validation.constraints.*;

public final class RecipeModels {
    private RecipeModels() {}
    public record Observation(@NotBlank @Size(max=120) String name,@io.swagger.v3.oas.annotations.media.Schema(nullable=true,description="Nombre d’unités visibles ; null si indéterminé ou non comptable") Integer count,String details) {}
    public record Provenance(@Size(max=24) String type,@Size(max=120) String publisher,@Size(max=2000) String sourceUrl,@Size(max=2000) String originalUrl,@Size(max=2000) String sourceRecipeId,@Size(max=200) String author,Instant consultedAt) {}
    public record SourceIngredient(String name,String quantityText,Double grams,Double count) {}
    public record SourceRecipe(String id,String name,Provenance provenance,Double servings,List<SourceIngredient> ingredients,Double preparedWeightGrams) {}
    public record DraftIngredient(String name,String originalText,String quantityText,String foodId,String foodName,
        Double referenceGrams,Double proposedGrams,Double referenceCount,Integer observedCount,boolean retained,String adaptation) {}
    public record Draft(String id,String name,Provenance provenance,List<DraftIngredient> ingredients,List<String> adaptations,Double sourceServings,Double proposedPreparedWeightGrams) {}
    public enum SearchMode { DISH, INGREDIENTS }
    public record SearchRequest(@NotBlank @Size(max=1000) String prompt,
        @Size(max=40) List<@NotBlank @Size(max=100) String> availableIngredients,
        @Size(max=80) @Pattern(regexp="(?i)(ANY|PERSONAL|TheMealDB)") String publisher,
        boolean searchPublicApi,@NotNull SearchMode mode) {}
    public enum Relevance { READY, ADAPT, LOW, MATCH }
    public record Assessment(String recipeId,Relevance relevance,String explanation) {}
    public record Suggestion(SourceRecipe recipe,Double ingredientCoverage,List<String> matchedIngredients,List<String> missingIngredients,boolean saved,Assessment assessment) {
        public Suggestion(SourceRecipe recipe,Double ingredientCoverage,List<String> matchedIngredients,List<String> missingIngredients,boolean saved) {
            this(recipe,ingredientCoverage,matchedIngredients,missingIngredients,saved,null);
        }
    }
    public record ToolUse(String name,String arguments,int resultCount) {}
    public record SearchResult(List<Suggestion> suggestions,List<String> warnings,String cachePolicy,
        String answer,List<String> interpretedIngredients,List<ToolUse> toolCalls) {
        public SearchResult(List<Suggestion> suggestions,List<String> warnings,String cachePolicy) {
            this(suggestions,warnings,cachePolicy,null,List.of(),List.of());
        }
    }
    public record SourceSuggestionRequest(@NotBlank @Size(max=160) String dishName,@Size(max=80) String referenceId,
        @NotNull @Size(min=1,max=30) List<@jakarta.validation.Valid Observation> observations) {}
    public record SourceSuggestion(Draft recipe) {}
    public record DraftRequest(@NotBlank @Size(max=80) String sourceRecipeId) {}
    public record SaveRequest(@NotBlank @Size(max=160) String name,boolean confirmed,@NotNull @Min(1) Integer analysisRevision) {}
}
