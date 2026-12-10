package fr.epita.s.soyer.itadaki.recipes;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;

/** Noms d'ingrédients pour la recherche de recettes ; la cuisson et les nutriments restent propres à la fiche Ciqual. */
public final class IngredientNames {
    private IngredientNames() {}
    private static final Map<String,List<String>> ALIASES=new LinkedHashMap<>();
    static {
        ALIASES.put("beef",List.of("steaks haches","steaks hache","steak hache","steaks","viande hachee","minced beef","lean minced steak","ground beef","beef patty","boeuf","beef","steak"));
        ALIASES.put("chicken",List.of("chicken breast","poulet","chicken"));
        ALIASES.put("salmon",List.of("saumon","salmon"));ALIASES.put("fish",List.of("poisson","fish","saumon","salmon","cabillaud","cod","colin","haddock","merlu"));ALIASES.put("lamb",List.of("agneau","lamb mince","lamb"));
        ALIASES.put("pork",List.of("porc","pork"));ALIASES.put("bacon",List.of("bacon","lardons"));
        ALIASES.put("burgerbun",List.of("pain special type hamburger","pain pour hamburger","pain hamburger","pain burger","burger bun","burger buns","hamburger buns","bun","buns"));
        ALIASES.put("tomato",List.of("cherry tomatoes","tomate cerise","tomatoes","tomato","tomates","tomate"));
        ALIASES.put("onion",List.of("red onions","red onion","spring onions","oignons","oignon","onions","onion"));
        ALIASES.put("garlic",List.of("garlic bulb","ail","garlic"));
        ALIASES.put("lettuce",List.of("salades verte","salade verte","salades","laitue","roquette","arugula","rocket","lettuce","salade","salad"));
        ALIASES.put("cheese",List.of("cheddar","emmental","parmesan","pecorino","fromage","cheese"));
        ALIASES.put("oliveoil",List.of("huile d olive","olive oil"));ALIASES.put("oil",List.of("vegetable oil","huile","oil"));
        ALIASES.put("egg",List.of("oeufs","oeuf","eggs","egg"));ALIASES.put("rice",List.of("riz","rice"));
        ALIASES.put("lasagnasheets",List.of("pates a lasagnes","pates a lasagne","feuilles de lasagnes","feuilles de lasagne","plaques de lasagnes","plaques de lasagne","lasagna sheets","lasagne sheets","lasagnes","lasagne","lasagna"));
        ALIASES.put("pasta",List.of("pates","pasta","penne","spaghetti","noodles","nouilles","macaroni"));
        ALIASES.put("spinach",List.of("epinards","epinard","spinach"));ALIASES.put("mushroom",List.of("champignons","champignon","mushrooms","mushroom"));
        ALIASES.put("tofu",List.of("tofu"));ALIASES.put("chickpea",List.of("pois chiches","pois chiche","chickpeas","chickpea","garbanzo"));
        ALIASES.put("pea",List.of("petits pois","petit pois","green peas","garden peas","peas","pea"));
        ALIASES.put("ham",List.of("jambon","cooked ham","ham"));
        ALIASES.put("lentil",List.of("lentilles","lentille","lentils","lentil"));
        ALIASES.put("carrot",List.of("carottes","carotte","carrots","carrot"));ALIASES.put("potato",List.of("pommes de terre","pomme de terre","potatoes","potato"));
        ALIASES.put("pepperbell",List.of("bell pepper","red pepper","green pepper","poivrons","poivron"));
        ALIASES.put("pepper",List.of("poivre","black pepper","pepper"));ALIASES.put("salt",List.of("sel","salt"));
        ALIASES.put("water",List.of("eau","water"));ALIASES.put("butter",List.of("beurre","butter"));ALIASES.put("cream",List.of("soured cream","sour cream","creme","cream"));
        ALIASES.put("milk",List.of("lait","milk"));ALIASES.put("flour",List.of("farine","flour"));ALIASES.put("sugar",List.of("sucre","sugar"));
        ALIASES.put("cucumber",List.of("concombre","cucumber"));ALIASES.put("pickle",List.of("cornichons","cornichon","gherkins","pickles","pickle"));
        ALIASES.put("mayonnaise",List.of("mayonnaise","mayo"));ALIASES.put("ketchup",List.of("ketchup"));
        ALIASES.put("lemon",List.of("citron","lemons","lemon"));ALIASES.put("parsley",List.of("persil","parsley"));
        ALIASES.put("coriander",List.of("coriandre","coriander","cilantro"));ALIASES.put("cumin",List.of("cumin"));
    }
    public static String normalize(String value) {
        return Normalizer.normalize((value==null ? "" : value).toLowerCase(Locale.ROOT).replace("œ","oe"),Normalizer.Form.NFD)
            .replaceAll("\\p{M}","").replaceAll("[^a-z0-9 ]"," ").replaceAll(" +"," ").trim();
    }
    private static boolean contains(String haystack,String needle) { return (" "+haystack+" ").contains(" "+needle+" "); }
    public static String key(String name) {
        String value=normalize(name);String best=null;int length=0;
        for(var e:ALIASES.entrySet()) for(String alias:e.getValue()) if(alias.length()>length && contains(value,alias)) { best=e.getKey();length=alias.length(); }
        if(best!=null) return best;
        return value.replaceAll("\\b(fresh|chopped|diced|large|small|finely|cooked|raw|de|du|des)\\b","").replaceAll(" +"," ").trim();
    }
    public static List<String> extract(String prompt) {
        String text=normalize(prompt);List<String> result=new ArrayList<>();
        for(var e:ALIASES.entrySet()) if(e.getValue().stream().anyMatch(a -> contains(text,a))) result.add(e.getKey());
        if(result.contains("oliveoil")) result.remove("oil");
        if(result.contains("pepperbell")) result.remove("pepper");
        return result;
    }
    public static String family(String name) {
        String n=normalize(name);
        if(n.contains("burger")) return "burger";
        if(contains(n,"pates") || contains(n,"pasta") || contains(n,"penne") || contains(n,"spaghetti")) return "pasta";
        if(contains(n,"salade") || contains(n,"salad")) return "salad";
        if(n.contains("brouill") || n.contains("scrambled")) return "scrambledegg";
        if(n.contains("pizza")) return "pizza";
        if(n.contains("soupe") || n.contains("soup")) return "soup";
        if(n.contains("poulet") || n.contains("chicken")) return "chicken";
        if(n.contains("saumon") || n.contains("salmon")) return "salmon";
        return n;
    }
    public static String englishDish(String name) {
        if(normalize(name).contains("carbonara"))return "carbonara";
        return switch(family(name)) { case "burger" -> "burger";case "pasta" -> "pasta";case "salad" -> "salad";case "scrambledegg" -> "scrambled eggs";case "chicken" -> "chicken";case "salmon" -> "salmon";case "soup" -> "soup"; default -> name; };
    }
    public static String englishIngredient(String key) { return switch(key) {case "burgerbun" -> "Bun";case "oliveoil" -> "Olive Oil";case "pepperbell" -> "Red Pepper";case "beef" -> "Beef";case "lettuce" -> "Lettuce";default -> key;}; }
}
