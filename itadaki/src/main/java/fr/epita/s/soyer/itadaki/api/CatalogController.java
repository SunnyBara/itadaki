package fr.epita.s.soyer.itadaki.api;

import fr.epita.s.soyer.itadaki.catalog.FoodCatalog;
import fr.epita.s.soyer.itadaki.ai.ReferenceCompatibility;
import fr.epita.s.soyer.itadaki.recipes.RecipeModels.Observation;
import fr.epita.s.soyer.itadaki.api.NutritionModels.*;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.constraints.*;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController @RequestMapping("/api/catalog") @Validated
public class CatalogController {
    private final FoodCatalog catalog;
    private final ReferenceCompatibility compatibility;
    public CatalogController(FoodCatalog catalog,ReferenceCompatibility compatibility) { this.catalog=catalog;this.compatibility=compatibility; }
    @GetMapping("/foods") @Operation(summary="Rechercher les références Ciqual pour 100 g")
    List<FoodView> search(@RequestParam @Size(min=2,max=120) String q,@RequestParam(defaultValue="12") @Min(1) @Max(30) int limit,
                         @RequestParam(defaultValue="true") boolean completeOnly) { return catalog.searchFoods(q,limit,completeOnly); }
    @GetMapping("/references") List<Candidate> references(@RequestParam @Size(min=2,max=120) String q,
        @RequestParam(required=false) @Size(max=160) String dish,
        @RequestParam(required=false) @Size(max=30) List<@NotBlank @Size(max=120) String> observed) {
        var choices=catalog.searchReferenceChoices(q,30);
        if(dish==null || dish.isBlank())return choices.stream().limit(12).toList();
        var foods=observed==null || observed.isEmpty() ? List.of(new Observation(dish,null,"")) :
            observed.stream().map(name -> new Observation(name,null,"")).toList();
        return choices.stream().filter(c -> compatibility.matchesDish(c,dish,foods)).limit(12).toList();
    }
    @GetMapping("/foods/{id}") FoodView food(@PathVariable String id) { return catalog.food(id); }
    @GetMapping("/recipes") List<RecipeDetails> recipes() { return catalog.listRecipes(); }
    @GetMapping("/recipes/{id}") RecipeDetails recipe(@PathVariable String id) { return catalog.recipe(id); }
}
