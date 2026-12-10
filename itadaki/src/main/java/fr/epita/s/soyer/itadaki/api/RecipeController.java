package fr.epita.s.soyer.itadaki.api;

import fr.epita.s.soyer.itadaki.recipes.RecipeWorkbench;
import fr.epita.s.soyer.itadaki.ai.RecipeAssistant;
import fr.epita.s.soyer.itadaki.ai.ReferenceCompatibility;
import fr.epita.s.soyer.itadaki.catalog.FoodCatalog;
import org.springframework.beans.factory.ObjectProvider;
import fr.epita.s.soyer.itadaki.recipes.RecipeModels.*;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;
import io.swagger.v3.oas.annotations.Operation;

@RestController @RequestMapping("/api/recipes")
public class RecipeController {
    private final FoodCatalog catalog;
    private final ReferenceCompatibility compatibility;
    private final RecipeWorkbench workbench;
    private final ObjectProvider<RecipeAssistant> assistant;
    public RecipeController(RecipeWorkbench workbench,ObjectProvider<RecipeAssistant> assistant,
        FoodCatalog catalog,ReferenceCompatibility compatibility){
        this.workbench=workbench;this.assistant=assistant;this.catalog=catalog;this.compatibility=compatibility;
    }
    @PostMapping("/search") @Operation(summary="Demander des recettes à l’IA ; outils de recherche et de consultation, sources vérifiées et pertinence expliquée, sans seuil de pourcentage")
    SearchResult search(@Valid @RequestBody SearchRequest request){
        var agent=assistant.getIfAvailable();
        if(agent!=null)return agent.search(request);
        var result=workbench.search(request);
        return new SearchResult(result.suggestions(),result.warnings(),result.cachePolicy(),
            "Mode démo : recherche déterministe, sans compréhension du prompt par un modèle.",
            request.availableIngredients()==null ? java.util.List.of() : request.availableIngredients(),java.util.List.of());
    }
    @PostMapping("/suggest") @Operation(summary="Trouver une recette source et ses quantités depuis un plat déjà identifié, sans nouvel appel au modèle ni sauvegarde")
    SourceSuggestion suggest(@Valid @RequestBody SourceSuggestionRequest request){
        if(request.referenceId()!=null && !compatibility.accepts(catalog.getCandidate(request.referenceId()),request.dishName(),request.observations()))
            return new SourceSuggestion(null);
        return new SourceSuggestion(workbench.suggestDraft(request.dishName(),request.observations(),null));
    }
}
