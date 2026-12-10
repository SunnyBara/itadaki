package fr.epita.s.soyer.itadaki.recipes;

import com.fasterxml.jackson.databind.ObjectMapper;
import fr.epita.s.soyer.itadaki.service.AppException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import java.net.URI;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Contrat HTTP du connecteur ; les réponses JSON sont simulées, pas le modèle réel. */
class PublishedRecipeSearchTest {
    static final String API="https://www.themealdb.com/api/json/v1/1/";
    @Test void jsonIngredientFiltersAreCombinedAndRecipeDetailsKeepApiProvenance() {
        var service=spy(new PublishedRecipes(new ObjectMapper()));var calls=new ArrayList<URI>();
        doAnswer(invocation -> {
            URI uri=invocation.getArgument(0);calls.add(uri);
            assertThat(uri.getHost()).isEqualTo("www.themealdb.com");
            if(uri.getPath().endsWith("lookup.php"))return "{\"meals\":[{\"idMeal\":\"100\",\"strMeal\":\"Lasagne\",\"strSource\":\"https://example.org/original\",\"strIngredient1\":\"Lasagne Sheets\",\"strMeasure1\":\"200 g\"}]}";
            if(uri.getPath().endsWith("filter.php"))return "{\"meals\":[{\"idMeal\":\"100\"}]}";
            return "{\"meals\":null}";
        }).when(service).fetch(any());
        var warnings=new ArrayList<String>();
        var results=service.search("lasagne",List.of("pâtes à lasagnes","viande de bœuf hachée","sauce tomate"),"TheMealDB",warnings);
        assertThat(results).hasSize(1);assertThat(warnings).isEmpty();
        assertThat(calls).extracting(URI::getQuery).contains("i=Lasagne+Sheets","i=Minced+Beef","i=Tomato+Sauce");
        assertThat(results.getFirst().provenance().sourceUrl()).isEqualTo(API+"lookup.php?i=100");
        assertThat(results.getFirst().provenance().originalUrl()).isEqualTo("https://example.org/original");
        assertThat(results.getFirst().ingredients().getFirst().grams()).isEqualTo(200);
        service.get("mealdb:100");verify(service,times(1)).fetch(URI.create(API+"lookup.php?i=100"));
    }
    @Test void explicitlyNamedRecipeRemainsInTheBoundedIngredientResults() {
        var service=spy(new PublishedRecipes(new ObjectMapper()));
        doAnswer(invocation -> {
            URI uri=invocation.getArgument(0);
            if(uri.getPath().endsWith("search.php"))return "{\"meals\":[{\"idMeal\":\"999\"}]}";
            if(uri.getPath().endsWith("filter.php"))return "{\"meals\":[{\"idMeal\":\"100\"},{\"idMeal\":\"101\"},{\"idMeal\":\"102\"},{\"idMeal\":\"103\"},{\"idMeal\":\"104\"},{\"idMeal\":\"105\"},{\"idMeal\":\"106\"},{\"idMeal\":\"107\"},{\"idMeal\":\"108\"}]}";
            return "{\"meals\":[{\"idMeal\":\""+uri.getQuery().substring(2)+"\",\"strMeal\":\"Recipe\"}]}";
        }).when(service).fetch(any());
        var results=service.search("named dish",List.of("huile","oignon","ail","carotte"),"TheMealDB",new ArrayList<>());
        assertThat(results).hasSize(8);assertThat(results.getFirst().id()).isEqualTo("mealdb:999");
        verify(service,times(8)).fetch(argThat(u -> u.getPath().endsWith("lookup.php")));
    }
    @Test void recipeUrlsAreRejectedBeforeNetwork() {
        var service=spy(new PublishedRecipes(new ObjectMapper()));
        for(String url:List.of(API+"lookup.php?i=100","https://www.marmiton.org/recettes/test.aspx",API+"lookup.php?i=100&redirect=1",
            "https://www.themealdb.com.evil.example/api/json/v1/1/lookup.php?i=100",API+"lookup.php?i=100#fragment",
            "https://user@www.themealdb.com/api/json/v1/1/lookup.php?i=100",API+"search.php?s=lasagne"))
            assertThatThrownBy(() -> service.get(url)).isInstanceOf(AppException.class);
        verify(service,never()).fetch(any());
    }
    @Test void unsupportedSourceNeverTriggersNetwork() {
        var service=spy(new PublishedRecipes(new ObjectMapper()));var warnings=new ArrayList<String>();
        assertThat(service.search("lasagne",List.of(),"Marmiton",warnings)).isEmpty();assertThat(warnings).hasSize(1);
        verify(service,never()).fetch(any());
    }
    @Test void unavailableApiIsNotReportedAsNoRecipeExisting() {
        var service=spy(new PublishedRecipes(new ObjectMapper()));
        doThrow(new AppException(HttpStatus.BAD_GATEWAY,"indisponible")).when(service).fetch(any());
        var warnings=new ArrayList<String>();assertThat(service.search("lasagne",List.of(),"TheMealDB",warnings)).isEmpty();
        assertThat(warnings).anyMatch(s -> s.contains("indisponible") && s.contains("ne signifie pas"));
    }
}
