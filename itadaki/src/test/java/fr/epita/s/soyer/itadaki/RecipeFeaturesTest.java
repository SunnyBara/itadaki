package fr.epita.s.soyer.itadaki;

import com.fasterxml.jackson.databind.*;
import fr.epita.s.soyer.itadaki.catalog.*;
import fr.epita.s.soyer.itadaki.domain.*;
import fr.epita.s.soyer.itadaki.recipes.*;
import fr.epita.s.soyer.itadaki.recipes.RecipeModels.*;
import fr.epita.s.soyer.itadaki.service.AppException;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.util.List;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.mockito.Mockito.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:recipe-features;DB_CLOSE_DELAY=-1","spring.jpa.hibernate.ddl-auto=create-drop"})
@ActiveProfiles("demo") @AutoConfigureMockMvc
class RecipeFeaturesTest {
    @Autowired MockMvc mvc; @Autowired ObjectMapper json;
    @Autowired MealRepository meals; @Autowired RecipeRepository recipes;
    @Autowired RecipeWorkbench workbench;
    @Autowired FoodCatalog catalog;
    @MockitoBean PublishedRecipes published;
    @BeforeEach void clear(){meals.deleteAll();recipes.deleteAll();}
    long meal() throws Exception {
        var out=new ByteArrayOutputStream();ImageIO.write(new BufferedImage(10,10,BufferedImage.TYPE_INT_RGB),"png",out);
        return json.readTree(mvc.perform(multipart("/api/meals").file(new MockMultipartFile("photo","meal.png","image/png",out.toByteArray())))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("id").asLong();
    }
    String burger(){return """
      {"name":"Burger personnel","ingredients":[
       {"foodId":"ciqual:2025:6255","grams":200,"unitCount":2},
       {"foodId":"ciqual:2025:7259","grams":80,"unitCount":1},
       {"foodId":"ciqual:2025:12726","grams":40,"unitCount":2}],
       "preparedWeightGrams":320,"servings":1,"notes":"Deux steaks cuits de la recette, pas de poids inféré sur la photo",
       "provenance":{"type":"PERSONAL","publisher":"Recette de Sunny"}}
      """;}
    JsonNode calculate(long id,String body) throws Exception {
        return json.readTree(mvc.perform(post("/api/meals/"+id+"/recipe").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }
    JsonNode save(long id,int revision,String name,boolean confirmed) throws Exception {
        return json.readTree(mvc.perform(post("/api/meals/"+id+"/recipe/save").contentType(MediaType.APPLICATION_JSON)
            .content(json.createObjectNode().put("name",name).put("confirmed",confirmed).put("analysisRevision",revision).toString()))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }
    @Test void calculateDoesNotSaveAndSavingRequiresExplicitCurrentConfirmation() throws Exception {
        long id=meal();calculate(id,burger());assertThat(recipes.count()).isZero();
        mvc.perform(post("/api/meals/"+id+"/recipe/save").contentType(MediaType.APPLICATION_JSON)
            .content("{\"name\":\"Burger\",\"confirmed\":false,\"analysisRevision\":2}")).andExpect(status().isBadRequest());
        mvc.perform(post("/api/meals/"+id+"/recipe/save").contentType(MediaType.APPLICATION_JSON)
            .content("{\"name\":\"Burger\",\"confirmed\":true,\"analysisRevision\":1}")).andExpect(status().isConflict());
        assertThat(recipes.count()).isZero();
        JsonNode result=save(id,2,"Burger personnel",true);
        String recipeId=result.at("/analyses/2/estimate/reference/id").asText();
        assertThat(recipeId).startsWith("recipe:");assertThat(recipes.count()).isEqualTo(1);
        assertThat(recipes.findById(recipeId).orElseThrow().getSourcePublisher()).isEqualTo("Recette de Sunny");
        save(id,3,"Burger personnel",true);assertThat(recipes.count()).isEqualTo(1);
    }
    @Test void publishedProvenanceIsStoredInColumnsAndRetainedAfterPersonalSave() throws Exception {
        long id=meal();String body=burger().replace("\"PERSONAL\"","\"PUBLISHED\"").replace("\"Recette de Sunny\"", "\"Marmiton\",\"sourceUrl\":\"https://www.marmiton.org/recettes/recette_home-burger_93645.aspx\",\"sourceRecipeId\":\"marmiton:93645\"");
        calculate(id,body);save(id,2,"Burger façon Marmiton — double steak",true);
        var saved=recipes.findAll().getFirst();
        assertThat(saved.getSourceType()).isEqualTo("PUBLISHED");assertThat(saved.getSourcePublisher()).isEqualTo("Marmiton");
        assertThat(saved.getSourceUrl()).contains("marmiton.org");
        mvc.perform(get("/api/catalog/recipes/"+saved.getId())).andExpect(jsonPath("$.reference.provenance.sourceRecipeId").value("marmiton:93645"));
    }
    @Test void twoSteaksInReferenceAreReusableButOneSteakTriggersAnAdaptation() throws Exception {
        long id=meal();calculate(id,burger());save(id,2,"Burger personnel",true);
        var two=List.of(new Observation("Steaks hachés",2,""),new Observation("Pain burger",1,""),new Observation("Cheddar",2,""));
        assertThat(workbench.fastMatch("Burger",two,null)).isPresent();
        assertThat(workbench.fastMatch("Burger",two,"Je veux préciser ma recette")).isEmpty();
        var one=List.of(new Observation("Steak haché",1,""),new Observation("Pain burger",1,""),new Observation("Cheddar",2,""));
        assertThat(workbench.fastMatch("Burger",one,null)).isEmpty();
        var source=workbench.source(recipes.findAll().getFirst().getId());Draft adapted=workbench.adapt(source,one);
        var meat=adapted.ingredients().stream().filter(i -> IngredientNames.key(i.name()).equals("beef")).findFirst().orElseThrow();
        assertThat(meat.referenceGrams()).isEqualTo(200.0);assertThat(meat.proposedGrams()).isEqualTo(100.0);
        assertThat(meat.referenceCount()).isEqualTo(2.0);assertThat(meat.observedCount()).isEqualTo(1);
        assertThat(workbench.computeIfComplete(adapted)).isPresent();assertThat(recipes.count()).isEqualTo(1);
    }
    @Test void sourceRecipeKeepsDoubleSteakAndNeverInventsBunWeight() {
        var source=new SourceRecipe("https://www.marmiton.org/recettes/recette_home-burger_93645.aspx","Burger maison",
            new Provenance("PUBLISHED","Marmiton","https://www.marmiton.org/recettes/recette_home-burger_93645.aspx",null,"93645","Anonyme",Instant.now()),1.0,
            List.of(new SourceIngredient("viande hachée pur boeuf","100 g",100.0,null),new SourceIngredient("pain pour hamburger","1",null,1.0)),null);
        Draft draft=workbench.adapt(source,List.of(new Observation("Steak haché",2,"Deux couches visibles"),new Observation("Pain burger",1,"")));
        assertThat(draft.ingredients().getFirst().proposedGrams()).isEqualTo(200.0);
        assertThat(draft.ingredients().getFirst().observedCount()).isEqualTo(2);
        assertThat(draft.ingredients().get(1).proposedGrams()).isNull();assertThat(workbench.computeIfComplete(draft)).isEmpty();
        assertThat(draft.provenance().publisher()).isEqualTo("Marmiton");assertThat(recipes.count()).isZero();
    }
    @Test void ingredientSearchKeepsPartialMatchesAndListsMissingItems() throws Exception {
        long id=meal();String recipe="""
          {"name":"Poulet riz tomate œuf et huile","ingredients":[
            {"foodId":"ciqual:2025:36018","grams":100},{"foodId":"ciqual:2025:9104","grams":100},
            {"foodId":"ciqual:2025:20358","grams":100},{"foodId":"ciqual:2025:22010","grams":100},
            {"foodId":"ciqual:2025:17270","grams":10}],"preparedWeightGrams":410,"servings":1}
          """;
        calculate(id,recipe);save(id,2,"Poulet riz tomate œuf et huile",true);
        var four=workbench.search(new SearchRequest("idées",List.of("poulet","riz","tomate","œuf"),"ANY",false,SearchMode.INGREDIENTS));
        assertThat(four.suggestions()).hasSize(1);assertThat(four.suggestions().getFirst().ingredientCoverage()).isEqualTo(.8);
        assertThat(four.suggestions().getFirst().missingIngredients()).hasSize(1).anyMatch(n -> n.toLowerCase().contains("huile"));
        assertThat(workbench.search(new SearchRequest("idées",List.of("poulet","riz","tomate"),"ANY",false,SearchMode.INGREDIENTS)).suggestions()).hasSize(1);
        assertThat(workbench.search(new SearchRequest("Poulet riz tomate œuf et huile",List.of(),"ANY",false,SearchMode.DISH)).suggestions().getFirst().ingredientCoverage()).isNull();
        verifyNoInteractions(published);
    }
    @Test void automaticRecipeReuseMustCoverEveryObservedFoodEvenAbove80Percent() throws Exception {
        long id=meal();
        calculate(id,"""
          {"name":"Poulet maison","ingredients":[
           {"foodId":"ciqual:2025:36018","grams":100},{"foodId":"ciqual:2025:9104","grams":100},
           {"foodId":"ciqual:2025:20358","grams":100},{"foodId":"ciqual:2025:22010","grams":100},
           {"foodId":"ciqual:2025:17270","grams":10}],"preparedWeightGrams":410,"servings":1}
          """);
        save(id,2,"Poulet maison",true);
        var seen=new java.util.ArrayList<Observation>();
        for(String name:List.of("Poulet","Riz","Tomate","Œuf","Huile d’olive"))seen.add(new Observation(name,null,""));
        assertThat(workbench.fastMatch("Poulet maison",seen,null)).isPresent();
        seen.add(new Observation("Tofu",null,"")); // 5/6 = 83 %, mais le tofu n'est pas dans la recette.
        assertThat(workbench.fastMatch("Poulet maison",seen,null)).isEmpty();
    }
    @Test void recipeCountAndProvenanceArePreservedWithoutAutomaticWebDatabaseInsertions() throws Exception {
        long id=meal();var source=new SourceRecipe("fixture:burger","Burger source",new Provenance("PUBLISHED","Marmiton","https://www.marmiton.org/recettes/recette_home-burger_93645.aspx",null,"93645","",Instant.now()),1.0,
            List.of(new SourceIngredient("Boeuf","100 g",100.0,1.0)),null);
        when(published.get("fixture:burger")).thenReturn(source);
        mvc.perform(post("/api/meals/"+id+"/recipe/source").contentType(MediaType.APPLICATION_JSON).content("{\"sourceRecipeId\":\"fixture:burger\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.analyses[1].estimate.recipeDraft.provenance.publisher").value("Marmiton"));
        assertThat(recipes.count()).isZero();
    }
    @Test void changingReferenceClearsStaleRecipeDraft() throws Exception {
        long id=meal();
        var source=new SourceRecipe("fixture:old","Ancienne recette",new Provenance("PERSONAL","test",null,null,null,null,null),1.0,
            List.of(new SourceIngredient("Boeuf","100 g",100.0,null)),null);
        when(published.get("fixture:old")).thenReturn(source);
        mvc.perform(post("/api/meals/"+id+"/recipe/source").contentType(MediaType.APPLICATION_JSON).content("{\"sourceRecipeId\":\"fixture:old\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.analyses[1].estimate.recipeDraft.name").value("Ancienne recette"));
        mvc.perform(patch("/api/meals/"+id+"/reference").contentType(MediaType.APPLICATION_JSON).content("{\"referenceId\":\"ciqual:2025:25135\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.analyses[2].estimate.recipeDraft").doesNotExist())
            .andExpect(jsonPath("$.analyses[2].estimate.reference.id").value("ciqual:2025:25135"))
            .andExpect(jsonPath("$.analyses[1].estimate.recipeDraft.name").value("Ancienne recette"));
    }
    @Test void incompatibleSelectedReferenceCannotKeepAnUnrelatedRecipe() throws Exception {
        mvc.perform(post("/api/recipes/suggest").contentType(MediaType.APPLICATION_JSON).content("""
            {"dishName":"Sauce carbonara, préemballée","referenceId":"ciqual:2025:11128",
             "observations":[{"name":"pâtes"},{"name":"lardons"},{"name":"parmesan"}]}
            """)).andExpect(status().isOk()).andExpect(jsonPath("$.recipe").doesNotExist());
        verifyNoInteractions(published);
    }
    @Test void carbonaraChoicesExcludeLexicalFalseMatches() throws Exception {
        var response=mvc.perform(get("/api/catalog/references").param("q","spaghetti carbonara").param("dish","spaghetti carbonara")
            .param("observed","pâtes","lardons","parmesan")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var choices=json.readTree(response);assertThat(choices.size()).isEqualTo(1);
        assertThat(choices.get(0).path("id").asText()).isEqualTo("ciqual:2025:25135");
        var generic=mvc.perform(get("/api/catalog/references").param("q","pâtes").param("dish","spaghetti carbonara")
            .param("observed","pâtes","lardons","parmesan")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(generic).size()).isEqualTo(1);
    }
    @Test void individualIngredientsNeverUsePreparedDishNutritionAsTheirFoodReference() {
        var source=new SourceRecipe("fixture:ingredients","Burger",new Provenance("PUBLISHED","Marmiton",null,null,null,null,Instant.now()),1.0,
            List.of(new SourceIngredient("viande hachée pur boeuf","100 g",100.0,null),
                new SourceIngredient("tomate si de saison","1",null,1.0),
                new SourceIngredient("cuillère à soupe de mayonnaise maison","1 cuillère",null,null),
                new SourceIngredient("emmental","10 g",10.0,null)),null);
        var draft=workbench.adapt(source,List.of());
        assertThat(draft.ingredients().getFirst().foodName()).containsIgnoringCase("haché");
        for(var part:draft.ingredients())if(part.foodId()!=null)
            assertThat(catalog.food(part.foodId()).groupCode()).isNotEqualTo("01");
        assertThat(draft.ingredients().get(2).foodName()).containsIgnoringCase("mayonnaise").doesNotContainIgnoringCase("sandwich");
        assertThat(draft.ingredients().get(3).foodName()).containsIgnoringCase("emmental");
        if(draft.ingredients().get(1).foodName()!=null)assertThat(draft.ingredients().get(1).foodName()).doesNotContainIgnoringCase("verte");
    }
    @Test void ingredientParsingHandlesFractionsAndLeavesUnweighedUnitsUnresolved() {
        assertThat(PublishedRecipes.parse("beef","1/2 kg").grams()).isEqualTo(500.0);
        assertThat(PublishedRecipes.parse("beef","1 1/2 kg").grams()).isEqualTo(1500.0);
        assertThat(PublishedRecipes.parse("beef","1½ kg").grams()).isEqualTo(1500.0);
        assertThat(PublishedRecipes.parse("bun","2").grams()).isNull();
        assertThat(PublishedRecipes.parse("bun","4-8").count()).isNull();
        assertThat(PublishedRecipes.parse("mayo","1 tablespoon").grams()).isNull();
    }
    @Test void sourceCoverageRecognizesPeasHamAndCarrotsAcrossFrenchAndEnglish() {
        var source=new SourceRecipe("fixture:pasta","Ham pasta",new Provenance("PUBLISHED","TheMealDB",null,null,null,null,null),null,
            List.of(new SourceIngredient("Peas","",null,null),new SourceIngredient("Carrots","",null,null),
                new SourceIngredient("Pasta","",null,null),new SourceIngredient("Ham","",null,null),new SourceIngredient("Olive oil","",null,null)),null);
        var match=evaluateRecipe(source,List.of("petits pois","carottes","pâtes","jambon"),"ANY").suggestions();
        assertThat(match).hasSize(1);assertThat(match.getFirst().ingredientCoverage()).isEqualTo(.8);
        assertThat(match.getFirst().missingIngredients()).containsExactly("Olive oil");
        assertThat(evaluateRecipe(source,List.of("petits pois","carottes","pâtes"),"ANY").suggestions()).hasSize(1);
    }
    @Test void lasagneCandidatesBelow80RemainAvailableWithMissingIngredients() {
        var source=new SourceRecipe("fixture:lasagnes","Lasagnes de test",new Provenance("PUBLISHED","Marmiton",null,null,null,null,null),null,
            List.of(new SourceIngredient("Lasagne sheets","",null,null),new SourceIngredient("Ground beef","",null,null),
                new SourceIngredient("Tomato sauce","",null,null),new SourceIngredient("Milk","",null,null),
                new SourceIngredient("Flour","",null,null),new SourceIngredient("Cheese","",null,null)),null);
        var result=evaluateRecipe(source,List.of("pâtes à lasagnes","viande de bœuf hachée","sauce tomate"),"Marmiton");
        assertThat(result.suggestions()).hasSize(1);
        assertThat(result.suggestions().getFirst().ingredientCoverage()).isEqualTo(.5);
        assertThat(result.suggestions().getFirst().missingIngredients()).containsExactly("Milk","Flour","Cheese");
        var complete=evaluateRecipe(source,List.of("pâtes à lasagnes","boeuf","tomate","lait","farine","fromage"),"Marmiton");
        assertThat(complete.suggestions()).hasSize(1);
    }
    SearchResult evaluateRecipe(SourceRecipe source,List<String> available,String publisher) {
        when(published.search(anyString(),anyList(),eq(publisher),anyList())).thenReturn(List.of(source));
        return workbench.search(new SearchRequest(source.name(),available,publisher,true,SearchMode.INGREDIENTS));
    }
    @Test void recipeSearchRequiresExplicitModeAndOldImportRouteIsRemoved() throws Exception {
        mvc.perform(post("/api/recipes/search").contentType(MediaType.APPLICATION_JSON).content("{\"prompt\":\"pizza\",\"searchPublicApi\":false}"))
            .andExpect(status().isBadRequest());
        mvc.perform(post("/api/recipes/import").contentType(MediaType.APPLICATION_JSON).content("{\"recipeId\":\"mealdb:52844\"}"))
            .andExpect(status().isNotFound());
        verifyNoInteractions(published);
    }
    @Test void recipeIdentifiersRejectUrlsBeforeAnyNetworkCall() {
        PublishedRecipes actual=new PublishedRecipes(json);
        assertThatThrownBy(() -> actual.get("http://127.0.0.1:8080/private")).isInstanceOf(AppException.class);
        assertThatThrownBy(() -> actual.get("https://localhost/private")).isInstanceOf(AppException.class);
        assertThatThrownBy(() -> actual.get("https://www.marmiton.org:8443/private")).isInstanceOf(AppException.class);
    }
}
