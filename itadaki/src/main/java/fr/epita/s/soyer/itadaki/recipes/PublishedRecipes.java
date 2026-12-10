package fr.epita.s.soyer.itadaki.recipes;

import com.fasterxml.jackson.databind.*;
import fr.epita.s.soyer.itadaki.recipes.RecipeModels.*;
import fr.epita.s.soyer.itadaki.service.AppException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.regex.*;

/** Connecteur JSON TheMealDB exclusivement. Aucune navigation ni analyse de page HTML. */
@Service
public class PublishedRecipes {
    private static final String MEALDB="https://www.themealdb.com/api/json/v1/1/";
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();
    private final ObjectMapper json;
    private record Cached(SourceRecipe recipe,Instant expires) {}
    private final Map<String,Cached> cache=Collections.synchronizedMap(new LinkedHashMap<>(64,.75f,true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String,Cached> e) {return size()>50;}
    });
    public PublishedRecipes(ObjectMapper json){this.json=json;}
    public SourceRecipe get(String id) {
        if(id.startsWith("mealdb:"))return meal(id.substring(7));
        throw new AppException(HttpStatus.BAD_REQUEST,"Utilisez un identifiant de recette mealdb:….");
    }
    private SourceRecipe remember(SourceRecipe r){cache.put(r.id(),new Cached(r,Instant.now().plus(Duration.ofHours(6))));return r;}
    public List<SourceRecipe> search(String dish,List<String> available,String publisher,List<String> warnings) {
        if(publisher!=null && !publisher.isBlank() && !Set.of("ANY","THEMEALDB").contains(publisher.toUpperCase(Locale.ROOT))) {
            warnings.add("Source publique non supportée : seule l'API TheMealDB est consultable.");return List.of();
        }
        Map<String,Integer> ids=new LinkedHashMap<>();
        try {
            if(dish!=null && !dish.isBlank())for(var row:read(MEALDB+"search.php?s="+encode(IngredientNames.englishDish(dish))).path("meals"))
                ids.putIfAbsent(row.path("idMeal").asText(),5); // Le nom demandé prime sur les quatre votes de filtres.
            // V1 fournit un filtre par ingrédient. Combinaison bornée côté outil, pas de prétention à l'API V2 multi-ingrédients.
            if(available!=null)for(String key:available.stream().distinct().limit(4).toList()) {
                try {
                    for(var row:read(MEALDB+"filter.php?i="+encode(apiIngredient(key))).path("meals"))
                        ids.merge(row.path("idMeal").asText(),1,Integer::sum);
                } catch(AppException e){warnings.add("Un filtre d'ingrédient TheMealDB n'a pas répondu.");}
            }
        } catch(AppException e){warnings.add("L'API TheMealDB est indisponible ; cela ne signifie pas qu'aucune recette n'existe.");}
        List<SourceRecipe> result=new ArrayList<>();
        for(var entry:ids.entrySet().stream().sorted(Map.Entry.<String,Integer>comparingByValue().reversed().thenComparing(Map.Entry::getKey)).limit(8).toList()) {
            try{result.add(meal(entry.getKey()));}catch(AppException e){warnings.add("Une fiche de recette TheMealDB trouvée n'a pas pu être lue.");}
        }
        return result;
    }
    private static String apiIngredient(String key) {
        return switch(IngredientNames.key(key)) {
            case "lasagnasheets" -> "Lasagne Sheets";case "beef" -> "Minced Beef";case "carrot" -> "Carrots";
            case "tomato" -> "Tomato Sauce";case "pea" -> "Peas";case "ham" -> "Ham";
            default -> IngredientNames.englishIngredient(key);
        };
    }
    private SourceRecipe meal(String id) {
        if(!id.matches("[0-9]{1,10}"))throw new AppException(HttpStatus.BAD_REQUEST,"Identifiant de recette invalide.");
        Cached c=cache.get("mealdb:"+id);if(c!=null && c.expires().isAfter(Instant.now()))return c.recipe();
        JsonNode node=read(MEALDB+"lookup.php?i="+id).path("meals").path(0);
        if(node.isMissingNode())throw new AppException(HttpStatus.NOT_FOUND,"Recette publique introuvable.");
        List<SourceIngredient> parts=new ArrayList<>();
        for(int i=1;i<=20;i++) {
            String name=node.path("strIngredient"+i).asText("").trim(),quantity=node.path("strMeasure"+i).asText("").trim();
            if(!name.isBlank())parts.add(parse(name,quantity));
        }
        return remember(new SourceRecipe("mealdb:"+id,node.path("strMeal").asText(),
            new Provenance("PUBLISHED","TheMealDB",MEALDB+"lookup.php?i="+id,node.path("strSource").asText(""),"mealdb:"+id,"",Instant.now()),null,parts,null));
    }
    public static SourceIngredient parse(String name,String quantity) {
        String text=quantity.replaceAll("(\\d)([½¼¾])","$1 $2").replace(',','.').replace("½","1/2").replace("¼","1/4").replace("¾","3/4");
        Double grams=null,count=null;
        Matcher mass=Pattern.compile("(?i)^\\s*(\\d+(?:\\.\\d+)?(?:\\s+\\d+/\\d+)?|\\d+/\\d+)\\s*(kg|grammes?|grams?|gr|g)\\b").matcher(text);
        if(mass.find()) {
            Double value=amount(mass.group(1));if(value!=null)grams=value*(mass.group(2).equalsIgnoreCase("kg") ? 1000 : 1);
        } else if(!text.toLowerCase(Locale.ROOT).matches(".*\\b(ml|cl|litre|litres|l|tablespoon|tablespoons|teaspoon|teaspoons|tsp|tbs|tbsp|cup|cups|cuillere|cuillères|cuillère|pinch|bunch|leaf|leaves|feuille|feuilles)\\b.*"))count=firstNumber(text);
        String cleaned=name.replaceFirst("(?i)^\\s*[0-9]+(?:[.,][0-9]+)?\\s*(?:kg|grammes?|grams?|gr|g)?\\s*(?:de |d['’])?","").trim();
        return new SourceIngredient(cleaned,quantity,grams,count);
    }
    private static Double amount(String value) {
        try {
            String v=value.trim();if(v.matches(".*\\d\\s*[-–]\\s*\\d.*"))return null;
            if(v.contains("/")) {
                String[] mixed=v.split(" +");String fraction=mixed[mixed.length-1];String[] p=fraction.split("/");
                double denominator=Double.parseDouble(p[1]);if(denominator==0)return null;
                return (mixed.length==2 ? Double.parseDouble(mixed[0]) : 0)+Double.parseDouble(p[0])/denominator;
            }
            return Double.valueOf(v);
        } catch(Exception e){return null;}
    }
    private static Double firstNumber(String text) {
        if(text==null || text.matches(".*\\d\\s*[-–à]\\s*\\d.*"))return null;
        Matcher m=Pattern.compile("^\\s*(\\d+\\s+\\d+/\\d+|\\d+/\\d+|\\d+(?:[.,]\\d+)?)").matcher(text);
        return m.find() ? amount(m.group(1).replace(',','.')) : null;
    }
    private JsonNode read(String url) {try{return json.readTree(fetch(URI.create(url)));}catch(AppException e){throw e;}catch(Exception e){throw new AppException(HttpStatus.BAD_GATEWAY,"Réponse du catalogue de recettes illisible.");}}
    String fetch(URI uri) {
        if(!"https".equalsIgnoreCase(uri.getScheme()) || !"www.themealdb.com".equalsIgnoreCase(uri.getHost()) ||
            uri.getRawUserInfo()!=null || (uri.getPort()!=-1 && uri.getPort()!=443) || !uri.getPath().startsWith("/api/json/v1/1/"))
            throw new AppException(HttpStatus.BAD_REQUEST,"Seule l'API JSON TheMealDB est autorisée.");
        try {
            var request=HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(12)).header("User-Agent","Itadaki-POC/2.0 (JSON recipe API client)").GET().build();
            var response=http.send(request,HttpResponse.BodyHandlers.ofInputStream());
            try(var input=response.body()) {
                if(response.statusCode()!=200)throw new AppException(HttpStatus.BAD_GATEWAY,"L’API de recettes n’a pas répondu correctement.");
                byte[] bytes=input.readNBytes(3_000_001);if(bytes.length>3_000_000)throw new AppException(HttpStatus.BAD_GATEWAY,"Réponse JSON de recette trop volumineuse.");
                return new String(bytes,StandardCharsets.UTF_8);
            }
        } catch(InterruptedException e) {Thread.currentThread().interrupt();throw new AppException(HttpStatus.BAD_GATEWAY,"Recherche de recette interrompue.");}
        catch(AppException e) {throw e;}catch(Exception e){throw new AppException(HttpStatus.BAD_GATEWAY,"L’API de recettes est indisponible.");}
    }
    private static String encode(String v){return URLEncoder.encode(v,StandardCharsets.UTF_8);}
}
