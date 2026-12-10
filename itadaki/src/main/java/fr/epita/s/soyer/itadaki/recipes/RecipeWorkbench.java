package fr.epita.s.soyer.itadaki.recipes;

import fr.epita.s.soyer.itadaki.api.NutritionModels.*;
import fr.epita.s.soyer.itadaki.catalog.FoodCatalog;
import fr.epita.s.soyer.itadaki.recipes.RecipeModels.*;
import org.springframework.stereotype.Service;
import java.util.*;

@Service
public class RecipeWorkbench {
    private final FoodCatalog catalog;
    private final PublishedRecipes published;
    public RecipeWorkbench(FoodCatalog catalog,PublishedRecipes published){this.catalog=catalog;this.published=published;}
    public SourceRecipe source(String id){return id.startsWith("recipe:") ? fromSaved(catalog.recipe(id)) : published.get(id);}
    public SearchResult search(SearchRequest request) {
        List<String> available=request.mode()==SearchMode.DISH || request.availableIngredients()==null ? List.of() : request.availableIngredients().stream().map(IngredientNames::key).distinct().toList();
        if(request.mode()!=SearchMode.DISH && available.isEmpty() && (request.prompt().contains(",") || IngredientNames.normalize(request.prompt()).startsWith("j ai ") || request.prompt().toLowerCase(Locale.ROOT).startsWith("ingrédients")))
            available=IngredientNames.extract(request.prompt());
        String publisher=request.publisher()==null ? "" : request.publisher();
        List<SourceRecipe> candidates=new ArrayList<>(catalog.listRecipes().stream().map(this::fromSaved).toList());
        List<String> warnings=new ArrayList<>();
        if(request.searchPublicApi() && !publisher.equalsIgnoreCase("PERSONAL"))candidates.addAll(published.search(request.prompt(),available,publisher,warnings));
        return select(request,available,publisher,candidates,warnings);
    }
    private SearchResult select(SearchRequest request,List<String> available,String publisher,List<SourceRecipe> candidates,List<String> warnings) {
        List<Suggestion> suggestions=new ArrayList<>();
        for(var recipe:candidates) {
            if(!publisher.isBlank() && !publisher.equalsIgnoreCase("ANY") && !publisher.equalsIgnoreCase("PERSONAL") &&
               !recipe.provenance().publisher().toLowerCase(Locale.ROOT).contains(publisher.toLowerCase(Locale.ROOT)))continue;
            if(publisher.equalsIgnoreCase("PERSONAL") && !"PERSONAL".equals(recipe.provenance().type()))continue;
            if(available.isEmpty()) {
                if(!matchesName(recipe.name(),request.prompt()))continue;
                suggestions.add(new Suggestion(recipe,null,List.of(),List.of(),recipe.id().startsWith("recipe:")));
            } else {
                Set<String> keys=new LinkedHashSet<>();List<String> matched=new ArrayList<>(),missing=new ArrayList<>();
                for(var ingredient:recipe.ingredients()) {
                    String key=IngredientNames.key(ingredient.name());if(!keys.add(key))continue;
                    if(available.contains(key))matched.add(ingredient.name());else missing.add(ingredient.name());
                }
                double coverage=keys.isEmpty() ? 0 : matched.size()/(double)keys.size();
                var suggestion=new Suggestion(recipe,coverage,matched,missing,recipe.id().startsWith("recipe:"));
                if(!matched.isEmpty())suggestions.add(suggestion);
            }
        }
        // Classement indicatif seulement : l'IA examine ensuite le rôle culinaire des ingrédients.
        suggestions.sort(Comparator.comparingInt((Suggestion s) -> s.matchedIngredients().size()).reversed()
            .thenComparing((Suggestion s) -> s.ingredientCoverage()==null ? 0 : -s.ingredientCoverage())
            .thenComparing(Suggestion::saved,Comparator.reverseOrder()));
        return new SearchResult(suggestions.stream().limit(12).toList(),warnings,
            "Recettes consultées à la demande, cache mémoire de 50 références pendant 6 h. Aucune sauvegarde automatique.");
    }
    public Optional<RecipeDetails> fastMatch(String name,List<Observation> observed,String preference) {
        // Une précision explicite doit toujours réexaminer la recette au lieu de réutiliser son résultat final.
        if(preference!=null && !preference.isBlank())return Optional.empty();
        String family=IngredientNames.family(name);Set<String> seen=new LinkedHashSet<>();observed.forEach(o -> seen.add(IngredientNames.key(o.name())));
        if(seen.isEmpty())return Optional.empty();
        List<RecipeDetails> matches=catalog.recipesForDish(name).stream().filter(r -> IngredientNames.family(r.name()).equals(family))
            .filter(r -> preferred(r,preference))
            .filter(r -> {
                Set<String> known=new HashSet<>();r.reference().components().forEach(c -> known.add(IngredientNames.key(c.foodName())));
                // Une application nutritionnelle automatique doit couvrir chaque aliment vu, sans assouplissement.
                if(!known.containsAll(seen))return false;
                double servings=r.reference().servings()==null ? 1 : r.reference().servings();
                for(var observation:observed)if(observation.count()!=null && observation.count()>0) {
                    var component=r.reference().components().stream().filter(c -> IngredientNames.key(c.foodName()).equals(IngredientNames.key(observation.name()))).findFirst();
                    if(component.isEmpty() || component.get().unitCount()==null || Math.abs(component.get().unitCount()/servings-observation.count())>.01)return false;
                }
                return true;
            }).sorted(Comparator.comparingLong(RecipeDetails::useCount).reversed()).toList();
        if(matches.size()==1)return Optional.of(matches.getFirst());
        if(matches.size()>1 && matches.getFirst().useCount()>matches.get(1).useCount())return Optional.of(matches.getFirst());
        return Optional.empty();
    }
    public Draft suggestDraft(String name,List<Observation> observed,String preference) {
        List<RecipeDetails> local=catalog.recipesForDish(name).stream().filter(r -> IngredientNames.family(r.name()).equals(IngredientNames.family(name)))
            .filter(r -> preferred(r,preference))
            .sorted(Comparator.comparingLong(RecipeDetails::useCount).reversed()).toList();
        if(!local.isEmpty())return adapt(fromSaved(local.getFirst()),observed);
        if(observed.size()>1) {
            List<String> warnings=new ArrayList<>();
            Set<String> seen=new HashSet<>();observed.forEach(o -> seen.add(IngredientNames.key(o.name())));
            String query=IngredientNames.englishDish(name);
            List<SourceRecipe> candidates=published.search(query,List.of(),preference,warnings);
            if(candidates.isEmpty())candidates=published.search(query,new ArrayList<>(seen),preference,warnings);
            SourceRecipe best=null;double bestScore=0;
            for(var candidate:candidates) {
                Set<String> needed=new HashSet<>();candidate.ingredients().forEach(i -> needed.add(IngredientNames.key(i.name())));
                long found=seen.stream().filter(needed::contains).count();
                double coverage=seen.isEmpty() ? 0 : found/(double)seen.size();
                double score=needed.isEmpty() ? 0 : found/(double)needed.size();
                boolean namedMatch=!IngredientNames.family(name).equals(IngredientNames.normalize(query)) &&
                    IngredientNames.normalize(candidate.name()).contains(IngredientNames.normalize(query));
                double rank=score+(namedMatch ? 1 : 0);
                if(coverage>=.6 && (score>=.4 || namedMatch) && rank>bestScore){best=candidate;bestScore=rank;}
            }
            if(best!=null)return adapt(best,observed);
        }
        return null;
    }
    public Optional<RecipeDetails> computeIfComplete(Draft draft) {
        if(draft==null || draft.proposedPreparedWeightGrams()==null || draft.proposedPreparedWeightGrams()<=0)return Optional.empty();
        if(draft.ingredients().stream().filter(DraftIngredient::retained).anyMatch(i -> i.foodId()==null || i.proposedGrams()==null))return Optional.empty();
        var lines=draft.ingredients().stream().filter(DraftIngredient::retained).map(i -> new RecipeLine(i.foodId(),i.proposedGrams(),
            i.observedCount()!=null ? i.observedCount() : i.referenceCount()!=null && Math.abs(i.referenceCount()-Math.rint(i.referenceCount()))<.001 ? (int)Math.rint(i.referenceCount()) : null)).toList();
        try{return Optional.of(catalog.previewRecipe(new RecipeRequest(draft.name(),lines,draft.proposedPreparedWeightGrams(),
            "Adaptation de la recette de référence. "+String.join(" ",draft.adaptations()),draft.provenance(),1.0)));}
        catch(Exception ignored){return Optional.empty();}
    }
    public Draft adapt(SourceRecipe source,List<Observation> observed) {
        List<DraftIngredient> parts=new ArrayList<>();List<String> changes=new ArrayList<>();
        double servings=source.servings()==null || source.servings()<=0 ? 1 : source.servings();
        if(source.servings()==null)changes.add("Le nombre de portions n'est pas renseigné par la source. Les quantités restent celles de la recette entière.");
        double delta=0;boolean allWeights=true;
        for(var ingredient:source.ingredients()) {
            String key=IngredientNames.key(ingredient.name());
            Observation observation=observed.stream().filter(o -> IngredientNames.key(o.name()).equals(key)).findFirst().orElse(null);
            Double grams=ingredient.grams()==null ? null : ingredient.grams()/servings;
            Double baseCount=ingredient.count()==null ? null : ingredient.count()/servings;
            String note=observation==null ? "Ingrédient de la recette source, présence non confirmée sur la photo." : "Repéré sur la photo ; identification à confirmer.";
            if(key.equals("beef") && IngredientNames.family(source.name()).equals("burger") && grams!=null && baseCount==null) {
                boolean oneBun=source.ingredients().stream().anyMatch(i -> IngredientNames.key(i.name()).equals("burgerbun") && i.count()!=null && Math.abs(i.count()/servings-1)<.01);
                if(oneBun){baseCount=1.0;note+=" Référence de travail : un steak par burger de la recette source, à confirmer.";}
            }
            Integer count=observation==null ? null : observation.count();
            Double proposed=grams;
            if(count!=null && baseCount!=null && baseCount>0 && Math.abs(count-baseCount)>.01) {
                if(grams!=null)proposed=grams*count/baseCount;
                String change=ingredient.name()+" : "+count+" unité(s) repérée(s), contre "+baseCount+" dans la référence ; quantité de recette multipliée par "+(count/baseCount)+".";
                changes.add(change);note+=" "+change;
            }
            FoodView food=ingredientFood(ingredient.name());
            parts.add(new DraftIngredient(ingredient.name(),ingredient.name()+" — "+ingredient.quantityText(),ingredient.quantityText(),
                food==null ? null : food.id(),food==null ? null : food.name(),grams,proposed,baseCount,count,true,note));
            if(grams==null || proposed==null)allWeights=false;else delta+=proposed-grams;
        }
        Set<String> sourceKeys=new HashSet<>();source.ingredients().forEach(i -> sourceKeys.add(IngredientNames.key(i.name())));
        for(var observation:observed) if(!sourceKeys.contains(IngredientNames.key(observation.name()))) {
            FoodView food=ingredientFood(observation.name());
            parts.add(new DraftIngredient(observation.name(),"Ajout issu de l'identification visuelle","",food==null ? null : food.id(),food==null ? null : food.name(),
                null,null,null,observation.count(),true,"Aliment repéré mais absent de la recette source. Quantité à renseigner."));allWeights=false;
        }
        if(parts.stream().anyMatch(i -> i.proposedGrams()==null))changes.add("Certaines quantités de recette sont exprimées en unités, cuillères ou non renseignées. Leur poids n'est pas inventé : confirmez-le pour calculer la recette adaptée.");
        Double weight=source.preparedWeightGrams()==null ? null : source.preparedWeightGrams()/servings;
        if(weight!=null && allWeights && Math.abs(delta)>.001){weight+=delta;changes.add("Le poids final de référence a été ajusté de la différence des ingrédients. Cette hypothèse de recette doit être confirmée, notamment après cuisson.");}
        return new Draft(source.id(),source.name(),source.provenance(),parts,changes,source.servings(),weight);
    }
    /** Une fiche de plat composé ne doit jamais servir à chiffrer un ingrédient simple. */
    private FoodView ingredientFood(String name) {
        String key=IngredientNames.key(name),text=IngredientNames.normalize(name);
        List<FoodView> candidates=new ArrayList<>(catalog.searchFoods(name,40,true));
        String query=switch(key) {
            case "beef" -> text.contains("hach") ? "boeuf steak hache" : "boeuf";
            case "mayonnaise" -> "mayonnaise";
            case "burgerbun" -> "bun";
            case "tomato" -> "tomate";
            default -> IngredientNames.englishIngredient(key);
        };
        candidates.addAll(catalog.searchFoods(query,40,true));
        return candidates.stream().distinct().filter(f -> IngredientNames.key(f.name()+" "+f.englishName()).equals(key))
            .filter(f -> !f.groupCode().equals("01"))
            .filter(f -> {
                String label=IngredientNames.normalize(f.name());
                if(label.equals(text))return true;
                for(String identity:List.of("emmental","cheddar","parmesan","mozzarella","gouda","edam","feta"))
                    if(text.contains(identity) && !label.contains(identity))return false;
                if(key.equals("mayonnaise") && !label.contains("mayonnaise"))return false;
                if(key.equals("tomato") && !text.contains("cerise") && !text.contains("verte") &&
                    !text.contains("marmande") && !text.contains("crim") && !text.contains("allonge") &&
                    label.matches(".*\\b(cerise|verte|marmande|crimee|allongee)\\b.*"))return false;
                if(text.contains("hach") && !label.contains("hach"))return false;
                if(label.contains("farci") && !text.contains("farci"))return false;
                if(label.contains("seche") && !text.contains("seche"))return false;
                if(Set.of("tomato","onion","carrot","lettuce","cucumber").contains(key) &&
                    !text.matches(".*\\b(cuit|cuite|roti|rotie|grille|grillee)\\b.*") && !label.contains("cru"))return false;
                return true;
            }).sorted(Comparator.comparingInt((FoodView f) -> IngredientNames.normalize(f.name()).equals(text) ? 0 :
                !text.matches(".*\\b(cuit|cuite|grille|grillee|poele|roti)\\b.*") && IngredientNames.normalize(f.name()).contains("cru") ? 1 : 2)
                .thenComparingInt(f -> f.name().contains("aliment moyen") ? 0 : 1)
                .thenComparingInt(f -> f.name().length())).findFirst().orElse(null);
    }
    private SourceRecipe fromSaved(RecipeDetails recipe) {
        var ref=recipe.reference();Provenance origin=ref.provenance()==null ? new Provenance("PERSONAL","Recette personnelle",null,null,recipe.id(),"",null) : ref.provenance();
        List<SourceIngredient> items=ref.components().stream().map(c -> new SourceIngredient(c.foodName(),c.grams()+" g",c.grams(),c.unitCount()==null ? null : c.unitCount().doubleValue())).toList();
        return new SourceRecipe(recipe.id(),recipe.name(),origin,ref.servings()==null ? 1.0 : ref.servings(),items,ref.preparedWeightGrams());
    }
    private boolean preferred(RecipeDetails recipe,String preference) {
        if(preference==null)return true;
        String requested=IngredientNames.normalize(preference);
        var origin=recipe.reference().provenance();
        String publisher=IngredientNames.normalize(origin==null ? recipe.reference().sourceName() : origin.publisher());
        if(requested.contains("themealdb"))return publisher.contains("themealdb");
        if(requested.contains("personnel") || requested.contains("ma recette"))return origin!=null && "PERSONAL".equals(origin.type());
        return true;
    }
    private boolean matchesName(String name,String query) {
        String a=IngredientNames.normalize(name),b=IngredientNames.normalize(query);
        return a.contains(b) || b.contains(a) || IngredientNames.family(name).equals(IngredientNames.family(query));
    }
}
