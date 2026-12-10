package fr.epita.s.soyer.itadaki.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import fr.epita.s.soyer.itadaki.api.NutritionModels.*;
import fr.epita.s.soyer.itadaki.api.Estimate;
import fr.epita.s.soyer.itadaki.recipes.RecipeModels.Provenance;
import java.time.Instant;
import java.net.URI;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import fr.epita.s.soyer.itadaki.service.AppException;
import jakarta.annotation.PostConstruct;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import java.text.Normalizer;
import java.util.*;

@Service
public class FoodCatalog {
    private final FoodRepository foods;
    private final RecipeRepository recipes;
    private final ObjectMapper json;
    private final TransactionTemplate transactions;
    private List<FoodView> index=List.of();
    public FoodCatalog(FoodRepository foods,RecipeRepository recipes,ObjectMapper json,TransactionTemplate transactions) {
        this.foods=foods;this.recipes=recipes;this.json=json;this.transactions=transactions;
    }
    @PostConstruct void load() {
        try(var stream=new ClassPathResource("nutrition/ciqual-2025.json").getInputStream()) {
            var data=json.readTree(stream).path("foods");
            List<FoodView> imported=new ArrayList<>();
            for(var node:data) imported.add(json.treeToValue(node,FoodView.class));
            transactions.executeWithoutResult(s -> {
                // Le catalogue importé possède ses propres identifiants versionnés ; les repas ne sont pas modifiés.
                foods.saveAllAndFlush(imported.stream().map(Food::new).toList());
            });
            index=foods.findAll().stream().map(Food::view).toList();
        } catch(Exception e) { throw new IllegalStateException("Impossible de charger le catalogue Ciqual officiel",e); }
    }
    public int count() { return index.size(); }
    public FoodView food(String id) { return foods.findById(id).map(Food::view).orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND,"Aliment de référence introuvable.")); }
    public List<FoodView> searchFoods(String query,int limit,boolean completeOnly) {
        List<String> tokens=tokens(query);
        if(tokens.isEmpty()) return List.of();
        return index.stream().filter(f -> !completeOnly || f.nutritionAvailable())
            .map(f -> Map.entry(f,score(f.name()+" "+f.englishName(),tokens)))
            .filter(e -> e.getValue()>0)
            .sorted(Comparator.<Map.Entry<FoodView,Double>>comparingDouble(Map.Entry::getValue).reversed().thenComparing(e -> e.getKey().name()))
            .limit(Math.min(30,Math.max(1,limit))).map(Map.Entry::getKey).toList();
    }
    public List<Candidate> search(String query,int limit) {
        List<Candidate> result=new ArrayList<>();
        for(FoodView food:searchFoods(query,limit,true)) result.add(candidate(food));
        List<String> tokens=tokens(query);
        recipes.findAll().stream().filter(r -> score(r.getName(),tokens)>0).limit(5)
            .map(this::decodeRecipe).forEach(r -> result.add(candidate(r)));
        return List.copyOf(result);
    }
    /** Une proposition de référence doit couvrir les termes demandés, pas un seul mot commun. */
    public List<Candidate> searchReferenceChoices(String query,int limit) {
        List<String> required=tokens(query);
        if(required.isEmpty())return List.of();
        return search(query,30).stream().filter(c -> {
            String text=c.label();
            if(!c.id().startsWith("recipe:"))text+=" "+food(c.id()).englishName();
            return tokens(text).containsAll(required);
        }).limit(limit).toList();
    }
    public Candidate getCandidate(String id) {
        return id.startsWith("recipe:") ? candidate(recipe(id)) : candidate(food(id));
    }
    public Reference reference(String id) {
        if(id.startsWith("recipe:")) return recipe(id).reference();
        FoodView f=food(id);
        if(!f.nutritionAvailable()) throw new AppException(HttpStatus.UNPROCESSABLE_ENTITY,"Cette référence contient des données manquantes ou bornées. Choisissez une référence complète.");
        return new Reference("CIQUAL_FOOD",f.id(),f.name(),f.sourceName(),f.sourceVersion(),f.sourceUrl(),List.of(),null,
            "Composition moyenne publiée pour 100 g. La recette exacte de la photo reste à confirmer. "+(f.notes()==null ? "" : f.notes()),new Provenance("CIQUAL",f.sourceName(),f.sourceUrl(),f.sourceUrl(),f.id(),"Anses",null),null);
    }
    public RecipeDetails recipe(String id) { return recipes.findById(id).map(this::decodeRecipe).orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND,"Recette de référence introuvable.")); }
    public List<RecipeDetails> listRecipes() { return recipes.findAll().stream().map(this::decodeRecipe).toList(); }
    public List<RecipeDetails> recipesForDish(String name) {return recipes.findByDishFamilyOrderByUseCountDesc(fr.epita.s.soyer.itadaki.recipes.IngredientNames.family(name)).stream().map(this::decodeRecipe).toList();}
    public RecipeDetails previewRecipe(RecipeRequest request) {
        double weight=request.preparedWeightGrams();
        if(!Double.isFinite(weight)) throw new AppException(HttpStatus.BAD_REQUEST,"Indiquez le poids final de la recette préparée.");
        List<RecipeComponent> parts=new ArrayList<>();
        Nutrients total=new Nutrients(0,0,0,0);
        for(var line:request.ingredients()) {
            if(!Double.isFinite(line.grams())) throw new AppException(HttpStatus.BAD_REQUEST,"Quantité d'ingrédient invalide.");
            FoodView food=food(line.foodId());
            if(!food.nutritionAvailable()) throw new AppException(HttpStatus.UNPROCESSABLE_ENTITY,"Les données de "+food.name()+" sont incomplètes.");
            parts.add(new RecipeComponent(food.id(),food.name(),line.grams(),food.nutrients(),food.sourceUrl(),food.notes(),line.unitCount()));
            total=total.plus(food.nutrients().scale(line.grams()/100));
        }
        Nutrients density=total.scale(100/weight);
        if(density.proteinGrams()+density.carbohydrateGrams()+density.fatGrams()>105 || density.energyKcal()>1000)
            throw new AppException(HttpStatus.BAD_REQUEST,"Le poids final est incohérent avec les ingrédients : vérifiez le poids après préparation et les quantités.");
        String id="draft:"+UUID.randomUUID();
        Provenance provenance=request.provenance()==null ? new Provenance("PERSONAL","Recette personnelle",null,null,null,"",Instant.now()) : request.provenance();
        validateSourceUrl(provenance.sourceUrl());validateSourceUrl(provenance.originalUrl());
        String publisher=provenance.publisher()==null || provenance.publisher().isBlank() ? "Recette personnelle" : provenance.publisher();
        Reference reference=new Reference("RECIPE_DRAFT",id,request.name(),publisher+" · adaptation non enregistrée","Ciqual 2025",
            provenance.sourceUrl(),parts,weight,request.notes(),provenance,request.servings()==null ? 1.0 : request.servings());
        return new RecipeDetails(id,request.name(),density,reference,0,null);
    }
    public RecipeDetails saveConfirmed(Estimate estimate,String name) {
        Reference ref=estimate.reference();
        if(ref==null || ref.components()==null || ref.components().isEmpty() || ref.preparedWeightGrams()==null)
            throw new AppException(HttpStatus.CONFLICT,"Renseignez et calculez d'abord une recette avec ses ingrédients et son poids final.");
        try {
            String signature=name.trim().toLowerCase(Locale.ROOT)+"|"+ref.preparedWeightGrams()+"|"+ref.servings()+"|"+
                (ref.provenance()==null ? "" : ref.provenance().publisher()+"|"+ref.provenance().sourceUrl())+"|"+
                ref.components().stream().sorted(Comparator.comparing(RecipeComponent::foodId).thenComparingDouble(RecipeComponent::grams))
                    .map(p -> p.foodId()+":"+p.grams()+":"+p.unitCount()).collect(java.util.stream.Collectors.joining(";"));
            String fingerprint=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(signature.getBytes(StandardCharsets.UTF_8)));
            var existing=recipes.findByFingerprint(fingerprint);
            if(existing.isPresent()) return decodeRecipe(existing.get());
            String id="recipe:"+UUID.randomUUID();
            Reference saved=new Reference("USER_RECIPE",id,name,ref.sourceName().replace("adaptation non enregistrée","recette validée"),ref.sourceVersion(),
                ref.sourceUrl(),ref.components(),ref.preparedWeightGrams(),ref.notes(),ref.provenance(),ref.servings());
            RecipeDetails result=new RecipeDetails(id,name,new Nutrients(estimate.energyKcal(),estimate.proteinGrams(),estimate.carbohydrateGrams(),estimate.fatGrams()),saved,0,null);
            recipes.saveAndFlush(new SavedRecipe(id,name,json.writeValueAsString(result),fingerprint,ref.provenance()));return result;
        } catch(AppException e){throw e;}catch(Exception e){throw new IllegalStateException("Impossible d'enregistrer la recette validée",e);}
    }
    public void recordUse(String id) { if(id!=null && id.startsWith("recipe:"))recipes.findById(id).ifPresent(r -> {r.markUsed();recipes.save(r);}); }
    private void validateSourceUrl(String value) {
        if(value==null || value.isBlank())return;
        try {URI uri=URI.create(value);if(!Set.of("http","https").contains(uri.getScheme()) || uri.getRawUserInfo()!=null)throw new IllegalArgumentException();}
        catch(Exception e){throw new AppException(HttpStatus.BAD_REQUEST,"La provenance doit contenir une URL HTTP ou HTTPS valide, sans identifiant.");}
    }
    private RecipeDetails decodeRecipe(SavedRecipe r) {
        try {var value=json.readValue(r.getSnapshotJson(),RecipeDetails.class);return new RecipeDetails(value.id(),value.name(),value.per100g(),value.reference(),r.getUseCount(),r.getLastUsedAt());}
        catch(Exception e){throw new IllegalStateException("Recette enregistrée illisible",e);}
    }
    private Candidate candidate(FoodView f) {
        return new Candidate(f.id(),f.name(),"CIQUAL_FOOD",f.nutrients(),f.sourceName(),f.sourceVersion(),f.sourceUrl(),f.notes());
    }
    private Candidate candidate(RecipeDetails r) {
        Reference ref=r.reference();return new Candidate(r.id(),r.name(),"USER_RECIPE",r.per100g(),ref.sourceName(),ref.sourceVersion(),ref.sourceUrl(),ref.notes());
    }
    static List<String> tokens(String text) {
        Set<String> stop=Set.of("de","du","des","a","au","aux","le","la","les","et","avec","en","un","une","d","l","the","and","with");
        return Arrays.stream(normalize(text).split(" +")).filter(s -> s.length()>1 && !stop.contains(s)).map(FoodCatalog::token).distinct().toList();
    }
    static String token(String text) {
        return switch(text) {
            case "oeufs" -> "oeuf";case "grillee","grilles","grillees" -> "grille";
            case "cuite","cuits","cuites" -> "cuit";case "crue","crus","crues" -> "cru";
            case "pates" -> "pates";default -> text.length()>5 && text.endsWith("s") ? text.substring(0,text.length()-1) : text;
        };
    }
    static String normalize(String text) {
        return Normalizer.normalize((text==null ? "" : text).toLowerCase(Locale.ROOT).replace("œ","oe"),Normalizer.Form.NFD)
            .replaceAll("\\p{M}","").replaceAll("[^a-z0-9 ]"," ").replaceAll(" +"," ").trim().replace("cheeseburger","burger fromage").replace("hamburger","burger");
    }
    static double score(String name,List<String> query) {
        if(query.isEmpty())return 0;
        List<String> words=Arrays.stream(normalize(name).split(" +")).map(FoodCatalog::token).toList();
        long matched=query.stream().filter(words::contains).count();
        return matched==0 ? 0 : matched*20.0+(matched==query.size() ? 30 : 0)-words.size()*.03;
    }
}
