package fr.epita.s.soyer.itadaki.api;

import fr.epita.s.soyer.itadaki.api.ApiModels.*;
import fr.epita.s.soyer.itadaki.api.NutritionModels.*;
import fr.epita.s.soyer.itadaki.recipes.RecipeModels.*;
import fr.epita.s.soyer.itadaki.catalog.FoodCatalog;
import fr.epita.s.soyer.itadaki.service.MealService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController @RequestMapping("/api") @Validated
@Tag(name="Repas",description="Identification, références pour 100 g, recettes et portions déclarées")
public class MealController {
    private final MealService service;
    private final ZoneId zone;
    private final String mode,model;
    private final FoodCatalog catalog;
    public MealController(MealService service,ZoneId zone,@Value("${itadaki.ai.mode}") String mode,
                          @Value("${spring.ai.ollama.chat.options.model}") String model,FoodCatalog catalog) {
        this.service=service;this.zone=zone;this.mode=mode;this.model=model;this.catalog=catalog;
    }
    @GetMapping("/config")
    Configuration configuration() { return new Configuration(mode,mode.equals("demo") ? "Simulation" : model,zone.getId(),8,"PER_100G",catalog.count(),"Anses — Ciqual 2025"); }
    @PostMapping(value="/meals",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary="Identifier un plat puis consulter une référence pour 100 g, sans deviner le poids de l'assiette")
    ResponseEntity<MealView> create(@RequestPart("photo") MultipartFile photo,@RequestParam(required=false) Instant eatenAt) {
        var result=service.create(photo,eatenAt);return ResponseEntity.created(java.net.URI.create("/api/meals/"+result.id())).body(result);
    }
    @GetMapping("/meals")
    MealPage list(@RequestParam(defaultValue="0") @Min(0) int page,@RequestParam(defaultValue="12") @Min(1) @Max(50) int size) { return service.list(page,size); }
    @GetMapping("/meals/{id}") MealView get(@PathVariable @Positive long id) { return service.get(id); }
    @GetMapping("/meals/{id}/photo") ResponseEntity<byte[]> photo(@PathVariable @Positive long id) {
        var photo=service.photo(id);return ResponseEntity.ok().contentType(MediaType.parseMediaType(photo.mimeType())).cacheControl(CacheControl.noStore()).header("X-Content-Type-Options","nosniff").body(photo.bytes());
    }
    @PostMapping("/meals/{id}/analyses")
    @Operation(summary="Préciser l'identification du plat puis rechercher une référence compatible")
    MealView reanalyze(@PathVariable @Positive long id,@Valid @RequestBody Feedback feedback) { return service.reanalyze(id,feedback.message()); }
    @PatchMapping("/meals/{id}/reference")
    @Operation(summary="Choisir explicitement une référence alimentaire ou recette déjà enregistrée")
    MealView reference(@PathVariable @Positive long id,@Valid @RequestBody ReferenceRequest request) { return service.setReference(id,request.referenceId()); }
    @PostMapping("/meals/{id}/recipe")
    @Operation(summary="Renseigner sa recette : ingrédients de référence, quantités et poids final après préparation")
    MealView recipe(@PathVariable @Positive long id,@Valid @RequestBody RecipeRequest request) { return service.useRecipe(id,request); }
    @PostMapping("/meals/{id}/recipe/source")
    MealView sourceRecipe(@PathVariable @Positive long id,@Valid @RequestBody DraftRequest request) {return service.useSourceRecipe(id,request.sourceRecipeId());}
    @PostMapping("/meals/{id}/recipe/save")
    @Operation(summary="Sauvegarder en recette personnelle uniquement après confirmation explicite, sans doublon identique")
    MealView saveRecipe(@PathVariable @Positive long id,@Valid @RequestBody SaveRequest request) {return service.savePersonalRecipe(id,request);}
    @PatchMapping("/meals/{id}/portion")
    @Operation(summary="Déclarer un poids consommé, ou null pour le retirer ; aucune portion n'est déduite d'une photo")
    MealView portion(@PathVariable @Positive long id,@Valid @RequestBody PortionRequest request) { return service.setPortion(id,request.grams()); }
    @DeleteMapping("/meals/{id}") @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable @Positive long id) { service.delete(id); }
    @GetMapping("/statistics")
    @Operation(summary="Sommer uniquement les repas ayant une référence pour 100 g et un poids consommé explicitement déclaré")
    Statistics statistics(@RequestParam(required=false) LocalDate from,@RequestParam(required=false) LocalDate to) {
        LocalDate end=to==null ? LocalDate.now(zone) : to;return service.statistics(from==null ? end.minusDays(6) : from,end);
    }
}
