package fr.epita.s.soyer.itadaki;

import com.fasterxml.jackson.databind.*;
import fr.epita.s.soyer.itadaki.catalog.*;
import fr.epita.s.soyer.itadaki.domain.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.time.Instant;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.hamcrest.Matchers.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:api-v2;DB_CLOSE_DELAY=-1","spring.jpa.hibernate.ddl-auto=create-drop"})
@ActiveProfiles("demo") @AutoConfigureMockMvc
class MealApiTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired MealRepository meals;
    @Autowired FoodCatalog catalog;
    @Autowired RecipeRepository recipes;
    @BeforeEach void clear() { meals.deleteAll();recipes.deleteAll(); }
    byte[] image() throws Exception { var out=new ByteArrayOutputStream();ImageIO.write(new BufferedImage(10,10,BufferedImage.TYPE_INT_RGB),"png",out);return out.toByteArray(); }
    JsonNode upload(String eatenAt) throws Exception {
        var req=multipart("/api/meals").file(new MockMultipartFile("photo","meal.png","image/png",image()));
        if(eatenAt!=null) req.param("eatenAt",eatenAt);
        return json.readTree(mvc.perform(req).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    }
    @Test void staticResourcesCannotReturnAnOldInterfaceAfterAReproducibleJarUpgrade() throws Exception {
        mvc.perform(get("/app.js").header("If-Modified-Since","Mon, 07 Dec 2026 12:00:00 GMT"))
            .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
            .andExpect(header().doesNotExist("Last-Modified"))
            .andExpect(content().string(containsString("confirmSaveRecipe")));
        mvc.perform(get("/index.html")).andExpect(status().isOk())
            .andExpect(content().string(containsString("/app.js?v=")));
    }
    @Test void importsOfficialCatalogAndSearchesAccentsAndBurgerAlias() throws Exception {
        assertThat(catalog.count()).isEqualTo(3484);
        mvc.perform(get("/api/catalog/foods").param("q","poulet grillé")).andExpect(status().isOk())
            .andExpect(content().string(containsString("ciqual:2025:36018")));
        mvc.perform(get("/api/catalog/foods").param("q","œuf brouillé")).andExpect(status().isOk())
            .andExpect(content().string(containsString("ciqual:2025:22502")));
        mvc.perform(get("/api/catalog/foods").param("q","burger")).andExpect(status().isOk())
            .andExpect(content().string(containsString("ciqual:2025:25413")));
        mvc.perform(get("/api/catalog/foods/ciqual:2025:36018")).andExpect(status().isOk())
            .andExpect(jsonPath("$.energyKcal").value(141.0)).andExpect(jsonPath("$.sourceUrl").value("https://doi.org/10.57745/RDMHWY"));
    }
    @Test void firstAnalysisIsPer100gWithoutInventedPortionOrConfidence() throws Exception {
        JsonNode result=upload("2026-12-01T12:00:00Z");
        assertThat(result.at("/analyses/0/estimate/basis").asText()).isEqualTo("PER_100G");
        assertThat(result.at("/analyses/0/calories").asDouble()).isEqualTo(141.0);
        assertThat(result.at("/analyses/0/estimate/portionGrams").isNull()).isTrue();
        assertThat(result.at("/analyses/0/estimate/confidencePercent").isNull()).isTrue();
        assertThat(result.at("/analyses/0/estimate/ingredients/0/estimatedGrams").isNull()).isTrue();
        assertThat(result.at("/analyses/0/portionCalories").isNull()).isTrue();
        mvc.perform(get("/api/statistics").param("from","2026-12-01").param("to","2026-12-01"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.mealCount").value(1))
            .andExpect(jsonPath("$.countedMeals").value(0)).andExpect(jsonPath("$.unquantifiedMeals").value(1))
            .andExpect(jsonPath("$.calories").value(0.0));
    }
    @Test void declaredPortionScalesReferenceAndCanBeRemovedWithoutChangingDensity() throws Exception {
        long id=upload("2026-12-01T12:00:00Z").path("id").asLong();
        mvc.perform(patch("/api/meals/"+id+"/portion").contentType(MediaType.APPLICATION_JSON).content("{\"grams\":150}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.analyses[1].calories").value(141.0))
            .andExpect(jsonPath("$.analyses[1].portionCalories").value(211.5));
        mvc.perform(get("/api/statistics").param("from","2026-12-01").param("to","2026-12-01"))
            .andExpect(jsonPath("$.countedMeals").value(1)).andExpect(jsonPath("$.calories").value(211.5));
        mvc.perform(patch("/api/meals/"+id+"/portion").contentType(MediaType.APPLICATION_JSON).content("{\"grams\":null}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.analyses[2].portionCalories").value(nullValue()));
        mvc.perform(get("/api/statistics").param("from","2026-12-01").param("to","2026-12-01")).andExpect(jsonPath("$.calories").value(0.0));
    }
    @Test void recipeUsesIndividualReferencesAndFinalCookedWeightWithAuditableSources() throws Exception {
        long id=upload("2026-12-01T12:00:00Z").path("id").asLong();
        String body="""
            {"name":"Poulet et riz maison","ingredients":[
             {"foodId":"ciqual:2025:36018","grams":150},
             {"foodId":"ciqual:2025:9104","grams":150}],"preparedWeightGrams":300,"notes":"Ingrédients cuits pesés"}
            """;
        JsonNode result=json.readTree(mvc.perform(post("/api/meals/"+id+"/recipe").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isOk()).andExpect(jsonPath("$.analyses[1].calories").value(148.0))
            .andExpect(jsonPath("$.analyses[1].estimate.proteinGrams").value(16.625))
            .andExpect(jsonPath("$.analyses[1].estimate.reference.components.length()").value(2))
            .andExpect(jsonPath("$.analyses[1].estimate.reference.preparedWeightGrams").value(300.0))
            .andReturn().getResponse().getContentAsString());
        assertThat(recipes.count()).isZero(); // Calculer ne sauvegarde pas une recette personnelle.
        assertThat(result.at("/analyses/1/estimate/reference/id").asText()).startsWith("draft:");
        mvc.perform(patch("/api/meals/"+id+"/portion").contentType(MediaType.APPLICATION_JSON).content("{\"grams\":200}"))
            .andExpect(jsonPath("$.analyses[2].portionCalories").value(296.0));
        // Même quantité d'ingrédients, poids préparé plus grand (eau ajoutée) : densité réduite.
        mvc.perform(post("/api/meals/"+id+"/recipe").contentType(MediaType.APPLICATION_JSON).content(body.replace(":300",":400")))
            .andExpect(status().isOk()).andExpect(jsonPath("$.analyses[3].calories").value(111.0));
    }
    @Test void changingReferencePreservesHistoryAndDeclaredPortion() throws Exception {
        long id=upload(null).path("id").asLong();
        mvc.perform(patch("/api/meals/"+id+"/portion").contentType(MediaType.APPLICATION_JSON).content("{\"grams\":100}"));
        mvc.perform(patch("/api/meals/"+id+"/reference").contentType(MediaType.APPLICATION_JSON).content("{\"referenceId\":\"ciqual:2025:25413\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.analyses.length()").value(3))
            .andExpect(jsonPath("$.analyses[0].calories").value(141.0))
            .andExpect(jsonPath("$.analyses[2].calories").value(251.0))
            .andExpect(jsonPath("$.analyses[2].portionCalories").value(251.0));
    }
    @Test void oldAnalysesRemainLegacyAndAreNeverRelabeledAsPer100g() throws Exception {
        Meal meal=new Meal(image(),"image/png",Instant.parse("2026-12-01T12:00:00Z"));
        meal.addAnalysis(new Analysis(meal,1,"OLLAMA",null,"""
            {"dishName":"Ancienne assiette","ingredients":[{"name":"Riz","estimatedGrams":150}],
            "proteinGrams":40,"carbohydrateGrams":52,"fatGrams":12,"confidencePercent":90,"explanation":"ancienne estimation"}
            """));
        long id=meals.saveAndFlush(meal).getId();
        mvc.perform(get("/api/meals/"+id)).andExpect(status().isOk())
            .andExpect(jsonPath("$.analyses[0].estimate.basis").value("LEGACY_PORTION"))
            .andExpect(jsonPath("$.analyses[0].calories").value(476.0));
        mvc.perform(get("/api/statistics").param("from","2026-12-01").param("to","2026-12-01"))
            .andExpect(jsonPath("$.countedMeals").value(0));
        mvc.perform(patch("/api/meals/"+id+"/portion").contentType(MediaType.APPLICATION_JSON).content("{\"grams\":150}"))
            .andExpect(status().isConflict());
    }
    @Test void missingDataAreNotSilentlyConvertedToZeroAndTracesAreLabeled() throws Exception {
        var source=json.readTree(new org.springframework.core.io.ClassPathResource("nutrition/ciqual-2025.json").getInputStream());
        String missing=null;
        for(var f:source.path("foods")) if(f.path("energyKcal").isNull() || f.path("proteinGrams").isNull()
            || f.path("carbohydrateGrams").isNull() || f.path("fatGrams").isNull()) { missing=f.path("id").asText();break; }
        assertThat(missing).isNotNull();
        long id=upload(null).path("id").asLong();
        mvc.perform(patch("/api/meals/"+id+"/reference").contentType(MediaType.APPLICATION_JSON)
            .content(json.createObjectNode().put("referenceId",missing).toString())).andExpect(status().isUnprocessableEntity());
        mvc.perform(get("/api/catalog/foods/ciqual:2025:17270")).andExpect(status().isOk())
            .andExpect(jsonPath("$.carbohydrateGrams").value(0.0)).andExpect(jsonPath("$.notes",containsString("traces")));
    }
    @Test void rejectsInvalidRecipeAndPortionWithoutCreatingVersion() throws Exception {
        long id=upload(null).path("id").asLong();
        mvc.perform(post("/api/meals/"+id+"/recipe").contentType(MediaType.APPLICATION_JSON).content("""
            {"name":"Test","ingredients":[{"foodId":"ciqual:2025:36018","grams":300}],"preparedWeightGrams":1}
            """)).andExpect(status().isBadRequest());
        mvc.perform(post("/api/meals/"+id+"/recipe").contentType(MediaType.APPLICATION_JSON).content("""
            {"name":"Test","ingredients":[{"foodId":"invented","grams":100}],"preparedWeightGrams":100}
            """)).andExpect(status().isNotFound());
        mvc.perform(patch("/api/meals/"+id+"/portion").contentType(MediaType.APPLICATION_JSON).content("{\"grams\":-1}"))
            .andExpect(status().isBadRequest());
        mvc.perform(get("/api/meals/"+id)).andExpect(jsonPath("$.analyses.length()").value(1));
        assertThat(recipes.count()).isZero();
    }
    @Test void validatesPhotosDatesPaginationAndPeriods() throws Exception {
        mvc.perform(multipart("/api/meals").file(new MockMultipartFile("photo","fake.png","image/png","not an image".getBytes()))).andExpect(status().isBadRequest());
        mvc.perform(multipart("/api/meals").file(new MockMultipartFile("photo",new byte[0]))).andExpect(status().isBadRequest());
        mvc.perform(multipart("/api/meals")).andExpect(status().isBadRequest());
        mvc.perform(multipart("/api/meals").file(new MockMultipartFile("photo","huge.png","image/png",new byte[8*1024*1024+1]))).andExpect(status().isPayloadTooLarge());
        mvc.perform(multipart("/api/meals").file(new MockMultipartFile("photo","meal.png","image/png",image())).param("eatenAt",Instant.now().plusSeconds(86400).toString())).andExpect(status().isBadRequest());
        mvc.perform(get("/api/meals").param("page","-1")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/meals").param("size","1000")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/statistics").param("from","2026-12-05").param("to","2026-12-01")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/statistics").param("from","2024-01-01").param("to","2026-12-01")).andExpect(status().isBadRequest());
    }
    @Test void usesParisDayBoundariesAndLatestDeclaredPortion() throws Exception {
        long id=upload("2026-12-01T23:30:00Z").path("id").asLong();
        upload("2026-12-02T23:00:00Z");
        mvc.perform(patch("/api/meals/"+id+"/portion").contentType(MediaType.APPLICATION_JSON).content("{\"grams\":100}"));
        mvc.perform(get("/api/statistics").param("from","2026-12-02").param("to","2026-12-02"))
            .andExpect(jsonPath("$.mealCount").value(1)).andExpect(jsonPath("$.countedMeals").value(1)).andExpect(jsonPath("$.calories").value(141.0));
    }
    @Test void deletesMealPhotoAndVersions() throws Exception {
        long id=upload(null).path("id").asLong();
        mvc.perform(get("/api/meals/"+id+"/photo")).andExpect(content().bytes(image()));
        mvc.perform(delete("/api/meals/"+id)).andExpect(status().isNoContent());
        mvc.perform(get("/api/meals/"+id)).andExpect(status().isNotFound());
        mvc.perform(get("/api/meals/"+id+"/photo")).andExpect(status().isNotFound());
    }
    @Test void servesInterfaceConfigDocumentationAndCorrectProtocolErrors() throws Exception {
        mvc.perform(get("/")).andExpect(forwardedUrl("index.html"));
        mvc.perform(get("/index.html")).andExpect(content().string(containsString("100 g")));
        mvc.perform(get("/api/config")).andExpect(jsonPath("$.nutritionBasis").value("PER_100G")).andExpect(jsonPath("$.catalogFoods").value(3484));
        var docs=json.readTree(mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
            .andExpect(jsonPath("$.paths['/api/meals/{id}/recipe']").exists()).andReturn().getResponse().getContentAsString());
        var countSchema=docs.at("/components/schemas/Observation/properties/count");
        assertThat(countSchema.path("nullable").asBoolean() || countSchema.path("type").toString().contains("null")).isTrue();
        mvc.perform(get("/api/does-not-exist")).andExpect(status().isNotFound());
        mvc.perform(put("/api/meals")).andExpect(status().isMethodNotAllowed());
        mvc.perform(post("/api/meals").contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isUnsupportedMediaType());
    }
}
