package fr.epita.s.soyer.itadaki;

import com.fasterxml.jackson.databind.*;
import com.sun.net.httpserver.HttpServer;
import fr.epita.s.soyer.itadaki.domain.MealRepository;
import fr.epita.s.soyer.itadaki.recipes.PublishedRecipes;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import java.awt.image.BufferedImage;
import java.io.*;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.hamcrest.Matchers.*;

/** Vrai client Spring AI, protocole Ollama simulé : les chiffres proviennent du catalogue H2, jamais du modèle. */
@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:ollama-v2;DB_CLOSE_DELAY=-1","spring.jpa.hibernate.ddl-auto=create-drop","spring.ai.model.embedding=none"})
@AutoConfigureMockMvc
class OllamaIntegrationTest {
    static final ObjectMapper JSON=new ObjectMapper();
    static final AtomicReference<String> vision=new AtomicReference<>(),selection=new AtomicReference<>();
    static final List<JsonNode> requests=new CopyOnWriteArrayList<>();
    static final HttpServer server=startServer();
    @MockitoBean PublishedRecipes published;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired MealRepository meals;
    @Autowired fr.epita.s.soyer.itadaki.catalog.RecipeRepository recipes;
    @Autowired fr.epita.s.soyer.itadaki.catalog.FoodCatalog catalog;
    @Autowired fr.epita.s.soyer.itadaki.ai.ReferenceCompatibility compatibility;
    static HttpServer startServer() {
        try {
            var instance=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
            instance.createContext("/api/chat",exchange -> {
                var request=JSON.readTree(exchange.getRequestBody());requests.add(request);
                boolean choose=request.at("/messages/0/content").asText().contains("Choisis une référence");
                var body=JSON.createObjectNode();body.put("model","gemma3:4b");body.put("created_at","2026-12-01T12:00:00Z");body.put("done",true);
                String content=vision.get();
                if(choose) {
                    String desired=JSON.readTree(selection.get()).path("referenceId").asText();int selected=desired.equals("NONE") ? -1 : 999;
                    var refs=JSON.readTree(request.at("/messages/1/content").asText()).path("references");
                    for(var ref:refs)if(ref.path("reference").path("id").asText().equals(desired))selected=ref.path("candidateNumber").asInt();
                    content=JSON.createObjectNode().put("candidateNumber",selected).toString();
                }
                body.putObject("message").put("role","assistant").put("content",content);
                body.put("prompt_eval_count",80);body.put("eval_count",70);byte[] bytes=JSON.writeValueAsBytes(body);
                exchange.getResponseHeaders().set("Content-Type","application/json");exchange.sendResponseHeaders(200,bytes.length);
                try(var output=exchange.getResponseBody()) {output.write(bytes);}
            });instance.start();return instance;
        } catch(IOException e) {throw new UncheckedIOException(e);}
    }
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.ai.ollama.base-url",() -> "http://127.0.0.1:"+server.getAddress().getPort());
    }
    @BeforeEach void reset() {
        meals.deleteAll();recipes.deleteAll();requests.clear();
        vision.set("""
            {"foodPresent":true,"dishName":"Poulet grillé","observedFoods":[{"name":"Poulet","count":null,"details":""}],"uncertainties":["Assaisonnement non identifiable"]}
            """);selection.set("{\"referenceId\":\"ciqual:2025:36018\"}");
    }
    @AfterAll static void stopServer() {server.stop(0);}
    MockMultipartFile photo() throws Exception {
        var bytes=new ByteArrayOutputStream();ImageIO.write(new BufferedImage(10,10,BufferedImage.TYPE_INT_RGB),"png",bytes);
        return new MockMultipartFile("photo","meal.png","image/png",bytes.toByteArray());
    }
    @Test void imageIdentificationThenConsultedCatalogSelectionCannotInventNumbers() throws Exception {
        mvc.perform(multipart("/api/meals").file(photo())).andExpect(status().isCreated())
            .andExpect(jsonPath("$.analyses[0].source").value("OLLAMA"))
            .andExpect(jsonPath("$.analyses[0].calories").value(141.0))
            .andExpect(jsonPath("$.analyses[0].estimate.proteinGrams").value(30.1))
            .andExpect(jsonPath("$.analyses[0].estimate.reference.id").value("ciqual:2025:36018"))
            .andExpect(jsonPath("$.analyses[0].estimate.portionGrams").value(nullValue()))
            .andExpect(jsonPath("$.analyses[0].estimate.ingredients[0].estimatedGrams").value(nullValue()));
        assertThat(requests).hasSize(2);
        assertThat(requests.getFirst().at("/messages/1/images/0").asText()).isNotBlank();
        assertThat(requests.getFirst().at("/format/properties/proteinGrams").isMissingNode()).isTrue();
        assertThat(requests.getLast().at("/format/properties/candidateNumber/type").asText()).isEqualTo("integer");
        assertThat(requests.getLast().at("/messages/1/content").asText()).contains("141.0","Anses");
    }
    @Test void visionSchemaAllowsUnknownCountsAndBoundsDescriptionsInsteadOfForcingInventedNumbers() throws Exception {
        mvc.perform(multipart("/api/meals").file(photo())).andExpect(status().isCreated())
            .andExpect(jsonPath("$.analyses[0].estimate.observations[0].count").value(nullValue()));
        var request=requests.getFirst();
        var types=request.at("/format/properties/observedFoods/items/properties/count/type");
        assertThat(types.isArray()).isTrue();assertThat(types.toString()).contains("integer","null");
        assertThat(request.at("/format/properties/observedFoods/items/properties/details/maxLength").asInt()).isEqualTo(160);
        assertThat(request.at("/format/properties/observedFoods/maxItems").asInt()).isEqualTo(30);
        assertThat(request.at("/messages/1/content").asText()).contains("observedFoods","count=null");
    }
    @Test void carbonaraDefaultUsesWholeDishAndRejectsSauceOrIncompatibleFoods() {
        var dish=candidate(catalog.food("ciqual:2025:25135"));
        var sauce=candidate(catalog.food("ciqual:2025:11128"));
        var observed=List.of(new fr.epita.s.soyer.itadaki.recipes.RecipeModels.Observation("pâtes",null,""),
            new fr.epita.s.soyer.itadaki.recipes.RecipeModels.Observation("lardons",null,""),
            new fr.epita.s.soyer.itadaki.recipes.RecipeModels.Observation("parmesan",null,""));
        assertThat(compatibility.defaultReference(List.of(sauce,dish),"Spaghetti carbonara",observed)).contains(dish);
        assertThat(compatibility.accepts(sauce,"Spaghetti carbonara",observed)).isFalse();
        assertThat(compatibility.defaultReference(List.of(dish),"Spaghetti carbonara",List.of(
            new fr.epita.s.soyer.itadaki.recipes.RecipeModels.Observation("pâtes",null,""),
            new fr.epita.s.soyer.itadaki.recipes.RecipeModels.Observation("saumon",null,"")))).isEmpty();
        assertThat(compatibility.defaultReference(List.of(dish),"Salade et pizza",observed)).isEmpty();
    }
    @Test void unknownOrUnconsultedReferenceReturnsNoNutritionInsteadOfInventingIt() throws Exception {
        selection.set("{\"referenceId\":\"invented\"}");
        mvc.perform(multipart("/api/meals").file(photo())).andExpect(status().isCreated())
            .andExpect(jsonPath("$.analyses[0].calories").value(nullValue()))
            .andExpect(jsonPath("$.analyses[0].estimate.reference").value(nullValue()));
    }
    @Test void noSuitableReferenceIsAnExplicitUnresolvedResult() throws Exception {
        selection.set("{\"referenceId\":\"NONE\"}");
        mvc.perform(multipart("/api/meals").file(photo())).andExpect(status().isCreated())
            .andExpect(jsonPath("$.analyses[0].estimate.basis").value("PER_100G"))
            .andExpect(jsonPath("$.analyses[0].estimate.energyKcal").value(nullValue()));
    }
    @Test void noFoodAndMalformedResponseDoNotSavePartialMeal() throws Exception {
        vision.set("{\"foodPresent\":false,\"dishName\":\"\",\"observedFoods\":[],\"uncertainties\":[]}");
        mvc.perform(multipart("/api/meals").file(photo())).andExpect(status().isBadRequest());
        vision.set("not JSON");mvc.perform(multipart("/api/meals").file(photo())).andExpect(status().isBadGateway());
        assertThat(meals.count()).isZero();
    }
    @Test void failedReanalysisPreservesOriginalAndSuccessfulReanalysisKeepsDeclaredWeight() throws Exception {
        var result=mvc.perform(multipart("/api/meals").file(photo())).andExpect(status().isCreated()).andReturn();
        long id=json.readTree(result.getResponse().getContentAsString()).path("id").asLong();
        mvc.perform(patch("/api/meals/"+id+"/portion").contentType(MediaType.APPLICATION_JSON).content("{\"grams\":200}"));
        vision.set("invalid");
        mvc.perform(post("/api/meals/"+id+"/analyses").contentType(MediaType.APPLICATION_JSON).content("{\"message\":\"Précise la cuisson.\"}"))
            .andExpect(status().isBadGateway());
        mvc.perform(get("/api/meals/"+id)).andExpect(jsonPath("$.analyses.length()").value(2));
        resetVision();
        mvc.perform(post("/api/meals/"+id+"/analyses").contentType(MediaType.APPLICATION_JSON).content("{\"message\":\"C’est du poulet grillé.\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.analyses[2].estimate.portionGrams").value(200.0))
            .andExpect(jsonPath("$.analyses[2].portionCalories").value(282.0));
    }
    @Test void confirmedRecipeReuseNeedsOnlyVisionAndContradictoryCountAdaptsWithoutSaving() throws Exception {
        var request=json.readValue("""
            {"name":"Burger personnel","ingredients":[
            {"foodId":"ciqual:2025:6255","grams":200,"unitCount":2},
            {"foodId":"ciqual:2025:7259","grams":80,"unitCount":1},
            {"foodId":"ciqual:2025:12726","grams":40,"unitCount":2}],
            "preparedWeightGrams":320,"servings":1,
            "provenance":{"type":"PERSONAL","publisher":"Recette personnelle"}}
            """,fr.epita.s.soyer.itadaki.api.NutritionModels.RecipeRequest.class);
        var preview=catalog.previewRecipe(request);
        catalog.saveConfirmed(fr.epita.s.soyer.itadaki.api.Estimate.sourced("Burger",List.of("Bœuf","Pain","Cheddar"),preview.reference(),preview.per100g(),List.of(),"",null),"Burger personnel");
        vision.set("""
            {"foodPresent":true,"dishName":"Burger","observedFoods":[
            {"name":"Steaks hachés","count":2,"details":"Deux couches visibles"},
            {"name":"Pain burger","count":1,"details":""},{"name":"Cheddar","count":2,"details":""}],"uncertainties":[]}
            """);
        mvc.perform(multipart("/api/meals").file(photo())).andExpect(status().isCreated())
            .andExpect(jsonPath("$.analyses[0].estimate.reference.type").value("USER_RECIPE"))
            .andExpect(jsonPath("$.analyses[0].estimate.observations[0].count").value(2));
        assertThat(requests).hasSize(1);org.mockito.Mockito.verifyNoInteractions(published);
        requests.clear();vision.set(vision.get().replace("\"count\":2,\"details\":\"Deux couches visibles\"","\"count\":1,\"details\":\"Une couche visible\""));
        mvc.perform(multipart("/api/meals").file(photo())).andExpect(status().isCreated())
            .andExpect(jsonPath("$.analyses[0].estimate.reference.type").value("RECIPE_DRAFT"))
            .andExpect(jsonPath("$.analyses[0].estimate.reference.components[0].grams").value(100.0));
        assertThat(requests).hasSize(1);assertThat(recipes.count()).isEqualTo(1);
    }
    @Test void sourceGuardsRejectRawMeatBabyFoodAndPateForCookedPasta() {
        var chicken=java.util.List.of(new fr.epita.s.soyer.itadaki.recipes.RecipeModels.Observation("Poulet",null,""));
        assertThat(compatibility.accepts(candidate(catalog.food("ciqual:2025:36017")),"Poulet grillé",chicken)).isFalse();
        assertThat(compatibility.accepts(candidate(catalog.food("ciqual:2025:25415")),"Poulet en dés",chicken)).isFalse();
        var paellas=catalog.searchFoods("paella",40,true);assertThat(paellas).isNotEmpty();
        for(var f:paellas)assertThat(compatibility.accepts(candidate(f),"Poulet en dés",chicken)).isFalse();
        var fishRice=List.of(new fr.epita.s.soyer.itadaki.recipes.RecipeModels.Observation("Riz",null,""),new fr.epita.s.soyer.itadaki.recipes.RecipeModels.Observation("Poisson",null,""));
        assertThat(compatibility.accepts(candidate(catalog.food("ciqual:2025:9104")),"Plat de riz et poisson",fishRice)).isFalse();
        var pasta=java.util.List.of(new fr.epita.s.soyer.itadaki.recipes.RecipeModels.Observation("Pâtes",null,""));
        for(var f:catalog.searchFoods("pâté",40,true))
            if(!f.name().toLowerCase().contains("pâte"))assertThat(compatibility.accepts(candidate(f),"Pâtes au bœuf",pasta)).isFalse();
        for(var f:catalog.searchFoods("bébé",40,true))
            assertThat(compatibility.accepts(candidate(f),"Saumon et riz",chicken)).isFalse();
    }
    @Test void fruitPlateCannotReceiveSeafoodRisottoOrSingleFruitNutrition() throws Exception {
        vision.set("""
            {"foodPresent":true,"dishName":"plat de fruits","observedFoods":[
              {"name":"tranches de pineapple","count":4,"details":""},
              {"name":"cerises","count":4,"details":""},{"name":"myrtilles","count":10,"details":""}],"uncertainties":[]}
            """);
        selection.set("{\"referenceId\":\"ciqual:2025:25188\"}");
        mvc.perform(multipart("/api/meals").file(photo())).andExpect(status().isCreated())
            .andExpect(jsonPath("$.analyses[0].estimate.reference").value(nullValue()))
            .andExpect(jsonPath("$.analyses[0].calories").value(nullValue()))
            .andExpect(jsonPath("$.analyses[0].estimate.proteinGrams").value(nullValue()))
            .andExpect(jsonPath("$.analyses[0].estimate.explanation").value(containsString("précisez")));
        assertThat(compatibility.accepts(candidate(catalog.food("ciqual:2025:25188")),"plat de fruits",
            List.of(new fr.epita.s.soyer.itadaki.recipes.RecipeModels.Observation("Ananas",null,""),
                new fr.epita.s.soyer.itadaki.recipes.RecipeModels.Observation("Myrtilles",null,"")))).isFalse();
    }
    @Test void saladAndPizzaRequireCompositionBeforeAnyRecipeOrReferenceSelection() throws Exception {
        // Le nom court ne doit pas masquer la seconde préparation observée.
        vision.set("""
            {"foodPresent":true,"dishName":"Salade César","observedFoods":[
             {"name":"Salade César","count":1,"details":""},{"name":"Pizza","count":1,"details":""}],"uncertainties":[]}
            """);
        selection.set("{\"referenceId\":\"ciqual:2025:25628\"}");
        mvc.perform(multipart("/api/meals").file(photo())).andExpect(status().isCreated())
            .andExpect(jsonPath("$.analyses[0].estimate.reference").value(nullValue()))
            .andExpect(jsonPath("$.analyses[0].estimate.recipeDraft").value(nullValue()))
            .andExpect(jsonPath("$.analyses[0].estimate.observations.length()").value(2))
            .andExpect(jsonPath("$.analyses[0].calories").value(nullValue()))
            .andExpect(jsonPath("$.analyses[0].portionCalories").value(nullValue()))
            .andExpect(jsonPath("$.analyses[0].estimate.uncertainties").value(hasItem(containsString("Plusieurs préparations"))));
        assertThat(requests).hasSize(1);org.mockito.Mockito.verifyNoInteractions(published);
        assertThat(compatibility.accepts(candidate(catalog.food("ciqual:2025:25628")),"Salade et pizza",
            List.of(new fr.epita.s.soyer.itadaki.recipes.RecipeModels.Observation("Pizza",1,"")))).isFalse();
    }
    @Test void genericNamesAndMissingObservationsCannotJustifyPreparedDishOrOffal() {
        var cauliflower=List.of(new fr.epita.s.soyer.itadaki.recipes.RecipeModels.Observation("chou-fleur",3,""),
            new fr.epita.s.soyer.itadaki.recipes.RecipeModels.Observation("chou-fleur",2,""));
        assertThat(compatibility.accepts(candidate(catalog.food("ciqual:2025:25131")),"Assiette de légumes",cauliflower)).isFalse();
        var chicken=List.of(new fr.epita.s.soyer.itadaki.recipes.RecipeModels.Observation("Poulet",null,""));
        assertThat(compatibility.accepts(candidate(catalog.food("ciqual:2025:40056")),"Poulet en morceaux",chicken)).isFalse();
        assertThat(compatibility.accepts(candidate(catalog.food("ciqual:2025:36018")),"Poulet grillé",List.of())).isFalse();
        // Des contrôles positifs évitent de remplacer les mauvaises références par une abstention systématique.
        assertThat(compatibility.accepts(candidate(catalog.food("ciqual:2025:36018")),"Poulet grillé",chicken)).isTrue();
        assertThat(compatibility.accepts(candidate(catalog.food("ciqual:2025:13028")),"Myrtille",
            List.of(new fr.epita.s.soyer.itadaki.recipes.RecipeModels.Observation("Myrtille",null,"")))).isTrue();
        assertThat(compatibility.accepts(candidate(catalog.food("ciqual:2025:22502")),"Œufs brouillés",
            List.of(new fr.epita.s.soyer.itadaki.recipes.RecipeModels.Observation("Œufs brouillés",null,"")))).isTrue();
    }
    @Test void emptyObservationsAskForPrecisionInsteadOfSelectingFromDishNameAlone() throws Exception {
        vision.set("{\"foodPresent\":true,\"dishName\":\"Poulet grillé\",\"observedFoods\":[],\"uncertainties\":[]}");
        mvc.perform(multipart("/api/meals").file(photo())).andExpect(status().isCreated())
            .andExpect(jsonPath("$.analyses[0].estimate.reference").value(nullValue()))
            .andExpect(jsonPath("$.analyses[0].calories").value(nullValue()));
        assertThat(requests).hasSize(1);
    }
    @Test void consumedCaloriesFollowOnlyLatestResolvedAnalysisAndDeclaredPortion() throws Exception {
        var created=mvc.perform(multipart("/api/meals").file(photo()).param("eatenAt","2026-12-01T12:00:00Z"))
            .andExpect(status().isCreated()).andReturn();
        long id=json.readTree(created.getResponse().getContentAsString()).path("id").asLong();
        mvc.perform(patch("/api/meals/"+id+"/portion").contentType(MediaType.APPLICATION_JSON).content("{\"grams\":150}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.analyses[1].calories").value(141.0))
            .andExpect(jsonPath("$.analyses[1].portionCalories").value(211.5));
        mvc.perform(get("/api/statistics").param("from","2026-12-01").param("to","2026-12-01"))
            .andExpect(jsonPath("$.countedMeals").value(1)).andExpect(jsonPath("$.calories").value(211.5))
            .andExpect(jsonPath("$.proteinGrams").value(45.2));
        selection.set("{\"referenceId\":\"NONE\"}");
        mvc.perform(post("/api/meals/"+id+"/analyses").contentType(MediaType.APPLICATION_JSON).content("{\"message\":\"Vérifie la référence.\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.analyses.length()").value(3))
            .andExpect(jsonPath("$.analyses[2].estimate.portionGrams").value(150.0))
            .andExpect(jsonPath("$.analyses[2].portionCalories").value(nullValue()));
        mvc.perform(get("/api/statistics").param("from","2026-12-01").param("to","2026-12-01"))
            .andExpect(jsonPath("$.countedMeals").value(0)).andExpect(jsonPath("$.unquantifiedMeals").value(1))
            .andExpect(jsonPath("$.calories").value(0.0));
        mvc.perform(patch("/api/meals/"+id+"/reference").contentType(MediaType.APPLICATION_JSON).content("{\"referenceId\":\"ciqual:2025:36018\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.analyses[3].portionCalories").value(211.5));
        mvc.perform(get("/api/statistics").param("from","2026-12-01").param("to","2026-12-01"))
            .andExpect(jsonPath("$.mealCount").value(1)).andExpect(jsonPath("$.calories").value(211.5));
        mvc.perform(patch("/api/meals/"+id+"/portion").contentType(MediaType.APPLICATION_JSON).content("{\"grams\":null}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.analyses.length()").value(5))
            .andExpect(jsonPath("$.analyses[0].calories").value(141.0))
            .andExpect(jsonPath("$.analyses[4].portionCalories").value(nullValue()));
        mvc.perform(get("/api/statistics").param("from","2026-12-01").param("to","2026-12-01"))
            .andExpect(jsonPath("$.countedMeals").value(0)).andExpect(jsonPath("$.calories").value(0.0));
    }
    fr.epita.s.soyer.itadaki.api.NutritionModels.Candidate candidate(fr.epita.s.soyer.itadaki.api.NutritionModels.FoodView food) {
        return new fr.epita.s.soyer.itadaki.api.NutritionModels.Candidate(food.id(),food.name(),"FOOD",food.nutrients(),food.sourceName(),food.sourceVersion(),food.sourceUrl(),food.notes());
    }
    void resetVision() { vision.set("{\"foodPresent\":true,\"dishName\":\"Poulet grillé\",\"observedFoods\":[{\"name\":\"Poulet\",\"count\":null,\"details\":\"\"}],\"uncertainties\":[]}"); }
}
