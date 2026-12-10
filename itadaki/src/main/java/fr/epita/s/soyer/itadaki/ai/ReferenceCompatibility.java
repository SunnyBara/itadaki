package fr.epita.s.soyer.itadaki.ai;

import fr.epita.s.soyer.itadaki.api.NutritionModels.Candidate;
import fr.epita.s.soyer.itadaki.catalog.FoodCatalog;
import fr.epita.s.soyer.itadaki.recipes.IngredientNames;
import fr.epita.s.soyer.itadaki.recipes.RecipeModels.Observation;
import org.springframework.stereotype.Component;
import java.util.*;

/** Garde-fous généraux de compatibilité : une provenance exacte ne suffit pas si l'aliment ne correspond pas au plat. */
@Component
public class ReferenceCompatibility {
    private final FoodCatalog catalog;
    public ReferenceCompatibility(FoodCatalog catalog){this.catalog=catalog;}
    public boolean accepts(Candidate candidate,String name,List<Observation> observed) {
        if(candidate.per100g()==null || observed.isEmpty() || needsComposition(name,observed))return false;
        if(candidate.id().startsWith("recipe:"))return true;
        var food=catalog.food(candidate.id());String label=IngredientNames.normalize(candidate.label()),query=IngredientNames.normalize(name);
        if((label.contains("mois") || label.contains("infantile") || label.contains("bebe")) && !(query.contains("bebe") || query.contains("mois")))return false;
        if(food.groupCode().equals("04") && label.matches(".*\\b(cru|crue|crus|crues)\\b.*") && !query.matches(".*\\b(cru|crue|tartare|sashimi|carpaccio|raw)\\b.*"))return false;
        String description=query+" "+IngredientNames.normalize(observed.toString());
        // Un nom d'animal ne suffit pas à justifier un abat particulier.
        for(String organ:List.of("coeur","foie","rognon","gesier","heart","liver","kidney","gizzard"))
            if(words(label).contains(organ) && !words(description).contains(organ))return false;
        Set<String> sourcePreparations=preparations(candidate.label()),seenPreparations=preparations(name);
        if(!sourcePreparations.isEmpty() && !seenPreparations.containsAll(sourcePreparations))return false;
        String referenceText=label+" "+IngredientNames.normalize(food.englishName());
        Set<String> supported=new HashSet<>(IngredientNames.extract(referenceText));
        // Ingrédients constitutifs explicites de ces types de plats, pas d'ajout de protéine cachée.
        if(sourcePreparations.contains("burger"))supported.add("burgerbun");
        if(sourcePreparations.contains("salad"))supported.add("lettuce");
        if(sourcePreparations.contains("pasta"))supported.add("pasta");
        if(label.contains("cheeseburger"))supported.add("cheese");
        // Le nom d'une préparation peut désigner ses composants sans les énumérer dans l'intitulé Ciqual.
        Set<String> observationSupport=new HashSet<>(supported);
        if(sourcePreparations.contains("pasta") && words(label).contains("carbonara") && words(query).contains("carbonara"))
            observationSupport.addAll(Set.of("pasta","bacon","pork","egg","cheese","cream"));
        for(var observation:observed)if(!represents(referenceText,observationSupport,observation.name()))return false;
        Set<String> seen=new HashSet<>(IngredientNames.extract(description));
        for(String protein:List.of("beef","chicken","salmon","fish","tofu","egg","lamb","pork"))
            if(supported.contains(protein) && !seen.contains(protein))return false;
        String family=IngredientNames.family(name),target=IngredientNames.family(candidate.label());
        Set<String> preparations=Set.of("burger","pasta","salad","scrambledegg","pizza","soup");
        if((preparations.contains(family) || preparations.contains(target)) && !family.equals(target))return false;
        if(observed.size()>1 && !family.equals("scrambledegg") && !food.groupCode().equals("01"))return false;
        if(observed.size()==1 && food.groupCode().equals("01") && !preparations.contains(family) && !label.contains(query))return false;
        if(family.equals("pasta") && label.matches(".*\\b(farcies|farci|farcis|farcie|ravioli|tortellini)\\b.*") &&
            !description.matches(".*\\b(farcies|farci|farcis|farcie|ravioli|tortellini)\\b.*"))return false;
        if((Set.of("burger","pizza","soup").contains(family) || observed.size()>1 && Set.of("salad","pasta").contains(family)) && !food.groupCode().equals("01"))return false;
        Set<String> proteins=Set.of("beef","chicken","salmon","fish","tofu","egg","lamb","pork","rice","pasta");
        if(observed.size()>1)for(var o:observed) {
            String key=IngredientNames.key(o.name());
            if(proteins.contains(key) && !IngredientNames.extract(candidate.label()).contains(key))return false;
        }
        return true;
    }
    /** Référence moyenne par défaut seulement pour un plat nommé, jamais sur un ingrédient générique seul. */
    public Optional<Candidate> defaultReference(List<Candidate> candidates,String name,List<Observation> observed) {
        Set<String> identity=words(name);identity.removeAll(GENERIC);
        identity.removeIf(term -> !IngredientNames.extract(term).isEmpty());
        identity.removeAll(Set.of("spaghetti","tagliatelle","penne","pizza","burger","hamburger","salade","soupe","sauce"));
        if(identity.isEmpty())return Optional.empty();
        return candidates.stream().filter(c -> !c.id().startsWith("recipe:"))
            .filter(c -> accepts(c,name,observed))
            .filter(c -> catalog.food(c.id()).groupCode().equals("01"))
            .filter(c -> words(c.label()).containsAll(identity)).findFirst();
    }
    public boolean matchesDish(Candidate candidate,String name,List<Observation> observed) {
        if(!accepts(candidate,name,observed))return false;
        Set<String> identity=words(name);identity.removeAll(GENERIC);
        identity.removeIf(term -> !IngredientNames.extract(term).isEmpty());
        identity.removeAll(Set.of("spaghetti","tagliatelle","penne","pizza","burger","hamburger","salade","soupe","sauce"));
        return words(candidate.label()).containsAll(identity);
    }
    /** Plusieurs préparations distinctes exigent leurs proportions : une fiche unique ne suffit pas. */
    public boolean needsComposition(String name,List<Observation> observed) {
        Set<String> types=new HashSet<>(preparations(name));
        observed.forEach(o -> types.addAll(preparations(o.name())));
        return types.size()>1;
    }
    private static Set<String> preparations(String text) {
        String n=IngredientNames.normalize(text);Set<String> result=new HashSet<>();
        Map<String,String> patterns=Map.of(
            "burger",".*\\b(hamburger|cheeseburger|burger|burgers)\\b.*",
            "salad",".*\\b(salade|salades|salad|salads)\\b.*",
            "pizza",".*\\b(pizza|pizzas)\\b.*",
            "pasta",".*\\b(pates|pasta|penne|spaghetti|lasagne|lasagnes|cannelloni|cannellonis|canellonis|ravioli|tortellini)\\b.*",
            "soup",".*\\b(soupe|soupes|soup|potage)\\b.*",
            "scrambledegg",".*(brouill|scrambled).*",
            "omelette",".*\\b(omelette|omelet)\\b.*");
        patterns.forEach((key,pattern) -> {if(n.matches(pattern))result.add(key);});return result;
    }
    private static boolean represents(String label,Set<String> supported,String observation) {
        Set<String> types=preparations(observation);
        if(!types.isEmpty())return preparations(label).containsAll(types);
        List<String> keys=IngredientNames.extract(observation);
        if(!keys.isEmpty())return supported.containsAll(keys);
        // Pour un nom absent du petit lexique, exiger ses termes discriminants dans la fiche.
        Set<String> terms=words(observation);terms.removeAll(GENERIC);
        return !terms.isEmpty() && words(label).containsAll(terms);
    }
    private static final Set<String> GENERIC=Set.of("de","du","des","au","aux","a","et","avec","en","le","la","les","un","une",
        "plat","assiette","bol","morceau","tranche","piece","aliment","legume","fruit","vert","cuit","cru","roti","grille",
        "dish","plate","bowl","slice","with","and","of","the","cooked","raw","roasted","grilled");
    private static Set<String> words(String text) {
        Set<String> result=new HashSet<>();
        for(String word:IngredientNames.normalize(text).split(" +"))
            result.add(word.length()>3 && word.endsWith("s") ? word.substring(0,word.length()-1) : word);
        return result;
    }

}
