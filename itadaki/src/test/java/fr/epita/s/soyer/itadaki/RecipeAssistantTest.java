package fr.epita.s.soyer.itadaki;

import com.fasterxml.jackson.databind.ObjectMapper;
import fr.epita.s.soyer.itadaki.ai.RecipeAssistant;
import fr.epita.s.soyer.itadaki.recipes.RecipeWorkbench;
import fr.epita.s.soyer.itadaki.recipes.RecipeModels.*;
import fr.epita.s.soyer.itadaki.service.AppException;
import org.junit.jupiter.api.*;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.*;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.http.HttpStatus;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Contrôle de l'orchestration et des contrats ; le modèle est simulé dans cette classe. */
class RecipeAssistantTest {
    ChatModel model;RecipeWorkbench workbench;RecipeAssistant agent;
    final ObjectMapper json=new ObjectMapper();
    final List<String> foods=List.of("petits pois","carottes","pâtes","jambon");
    @BeforeEach void setup() {
        model=mock(ChatModel.class);workbench=mock(RecipeWorkbench.class);agent=new RecipeAssistant(model,workbench,json);
        var recipe=new SourceRecipe("recipe:verified","Pâtes légumes jambon",new Provenance("PERSONAL","Recette de test",null,null,null,null,null),1.0,
            foods.stream().map(s -> new SourceIngredient(s,"",null,null)).toList(),null);
        when(workbench.search(any())).thenReturn(new SearchResult(List.of(new Suggestion(recipe,1.0,foods,List.of(),true)),List.of(),"test"));
    }
    SearchRequest request(boolean publicApi){return new SearchRequest("J'ai des petits pois des carrottes des pattes du jambon, tu proposes quoi ?",List.of(),"ANY",publicApi,SearchMode.INGREDIENTS);}
    ChatResponse tool(String name,String arguments){return new ChatResponse(List.of(new Generation(AssistantMessage.builder().content("")
        .toolCalls(List.of(new AssistantMessage.ToolCall("call-"+UUID.randomUUID(),"function",name,arguments))).build())));}
    ChatResponse assessed(String id,String relevance) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage("{\"answer\":\"Recette source consultée, ingrédients manquants à confirmer.\",\"recipeIds\":[\""+id+"\"],\"assessments\":[{\"recipeId\":\""+id+"\",\"relevance\":\""+relevance+"\",\"explanation\":\"La base du plat correspond aux ingrédients déclarés.\"}]}"))));
    }
    ChatResponse answer(String id){return assessed(id,"READY");}
    String searchArgs() throws Exception {return json.writeValueAsString(Map.of("query","pasta","availableIngredients",foods,"publisher","ANY"));}
    @Test void modelChoosesSearchThenReadAndReceivesRealToolResults() throws Exception {
        var step=new AtomicInteger();
        when(model.call(any(Prompt.class))).thenAnswer(invocation -> {
            var prompt=invocation.getArgument(0,Prompt.class);int n=step.getAndIncrement();
            if(n==0)return tool("searchRecipes",searchArgs());
            assertThat(prompt.getInstructions().toString()).contains("recipe:verified");
            return n==1 ? tool("readRecipe","{\"recipeId\":\"recipe:verified\"}") : answer("recipe:verified");
        });
        var result=agent.search(request(false));
        assertThat(result.suggestions()).hasSize(1);assertThat(result.interpretedIngredients()).containsExactlyElementsOf(foods);
        assertThat(result.toolCalls()).extracting(ToolUse::name).containsExactly("searchRecipes","readRecipe");
        verify(workbench).search(new SearchRequest("pasta",foods,"ANY",false,SearchMode.INGREDIENTS));
    }
    @Test void prematureFinalSelectionGetsFeedbackBeforeTheModelChoosesToRead() throws Exception {
        var step=new AtomicInteger();
        when(model.call(any(Prompt.class))).thenAnswer(invocation -> {
            int n=step.getAndIncrement();
            if(n==0)return tool("searchRecipes",searchArgs());
            if(n==1)return answer("recipe:verified");
            if(n==2){
                assertThat(invocation.getArgument(0,Prompt.class).getInstructions().toString()).contains("Validation des sources");
                return tool("readRecipe","{\"recipeId\":\"recipe:verified\"}");
            }
            return answer("recipe:verified");
        });
        var result=agent.search(request(false));
        assertThat(result.toolCalls()).extracting(ToolUse::name).containsExactly("searchRecipes","readRecipe");
        verify(model,times(4)).call(any(Prompt.class));
    }
    @Test void plainTextNoResultIsReformattedByTheModelWithoutInventingRecipes() {
        when(model.call(any(Prompt.class))).thenReturn(
            new ChatResponse(List.of(new Generation(new AssistantMessage("Aucune recette compatible. Précisez vos ingrédients.")))),
            new ChatResponse(List.of(new Generation(new AssistantMessage("{\"answer\":\"Aucune recette compatible.\",\"recipeIds\":[]}")))));
        var result=agent.search(request(false));
        assertThat(result.suggestions()).isEmpty();assertThat(result.answer()).contains("Aucune recette");
        verify(model,times(2)).call(any(Prompt.class));verifyNoInteractions(workbench);
    }
    @Test void trailingJsonGarbageMustBeReformattedBeforeBeingAccepted() {
        when(model.call(any(Prompt.class))).thenReturn(
            new ChatResponse(List.of(new Generation(new AssistantMessage("{\"answer\":\"Précisez.\",\"recipeIds\":[],\"assessments\":[]}}")))),
            new ChatResponse(List.of(new Generation(new AssistantMessage("{\"answer\":\"Précisez vos ingrédients.\",\"recipeIds\":[],\"assessments\":[]}")))));
        assertThat(agent.search(request(false)).suggestions()).isEmpty();verify(model,times(2)).call(any(Prompt.class));
    }
    @Test void dishModeFindsARecipeWithoutEvaluatingOrInventingAnInventory() throws Exception {
        when(model.call(any(Prompt.class))).thenReturn(tool("searchRecipes",searchArgs()),tool("readRecipe","{\"recipeId\":\"recipe:verified\"}"),assessed("recipe:verified","READY"));
        var result=agent.search(new SearchRequest("Pâtes au jambon",List.of(),"ANY",true,SearchMode.DISH));
        verify(workbench).search(new SearchRequest("pasta",List.of(),"ANY",true,SearchMode.DISH));
        assertThat(result.interpretedIngredients()).isEmpty();assertThat(result.answer()).contains("recette trouvée").doesNotContain("inventaire");
        var found=result.suggestions().getFirst();assertThat(found.assessment().relevance()).isEqualTo(Relevance.MATCH);
        assertThat(found.ingredientCoverage()).isNull();assertThat(found.missingIngredients()).isEmpty();
    }
    @Test void ingredientModePassesTheInterpretedIngredientsToTheTools() throws Exception {
        when(model.call(any(Prompt.class))).thenReturn(tool("searchRecipes",searchArgs()),tool("readRecipe","{\"recipeId\":\"recipe:verified\"}"),answer("recipe:verified"));
        var result=agent.search(new SearchRequest("Que faire avec ces aliments ?",foods,"ANY",true,SearchMode.INGREDIENTS));
        verify(workbench).search(new SearchRequest("pasta",foods,"ANY",true,SearchMode.INGREDIENTS));
        assertThat(result.interpretedIngredients()).containsExactlyElementsOf(foods);
        assertThat(result.suggestions().getFirst().assessment().relevance()).isEqualTo(Relevance.READY);
    }
    @Test void ingredientModeCannotSearchWithoutIdentifyingAnyIngredients() {
        when(model.call(any(Prompt.class))).thenReturn(tool("searchRecipes","{\"query\":\"pizza\",\"availableIngredients\":[],\"publisher\":\"ANY\"}"),
            new ChatResponse(List.of(new Generation(new AssistantMessage("{\"answer\":\"Quels ingrédients avez-vous ?\",\"recipeIds\":[],\"assessments\":[]}")))));
        var result=agent.search(new SearchRequest("Que préparer ?",List.of(),"ANY",true,SearchMode.INGREDIENTS));
        assertThat(result.suggestions()).isEmpty();assertThat(result.warnings()).anyMatch(s -> s.contains("au moins un ingrédient"));verifyNoInteractions(workbench);
    }
    @Test void modelCannotReturnAnUnconsultedRecipe() {
        when(model.call(any(Prompt.class))).thenReturn(answer("invented:123"));
        assertThatThrownBy(() -> agent.search(request(false))).isInstanceOfSatisfying(AppException.class,e -> assertThat(e.status()).isEqualTo(HttpStatus.BAD_GATEWAY));
        verifyNoInteractions(workbench);
    }
    @Test void explicitInventoryPublisherAndApiPermissionStayUnderUserControl() throws Exception {
        when(model.call(any(Prompt.class))).thenReturn(tool("searchRecipes",json.writeValueAsString(Map.of("query","pasta","availableIngredients",List.of("huile"),"publisher","Marmiton"))),tool("readRecipe","{\"recipeId\":\"recipe:verified\"}"),answer("recipe:verified"));
        agent.search(new SearchRequest("Des idées",foods,"PERSONAL",false,SearchMode.INGREDIENTS));
        verify(workbench).search(new SearchRequest("pasta",foods,"PERSONAL",false,SearchMode.INGREDIENTS));
    }
    @Test void inventoryCannotBeExpandedDuringTheSearch() throws Exception {
        when(model.call(any(Prompt.class))).thenReturn(tool("searchRecipes",searchArgs()),
            tool("searchRecipes",json.writeValueAsString(Map.of("query","pasta salad","availableIngredients",List.of("petits pois","carottes","pâtes","jambon","huile"),"publisher","ANY"))),tool("readRecipe","{\"recipeId\":\"recipe:verified\"}"),answer("recipe:verified"));
        var result=agent.search(request(true));
        assertThat(result.warnings()).anyMatch(s -> s.contains("ne doit pas changer"));
        verify(workbench,times(1)).search(any());assertThat(result.interpretedIngredients()).containsExactlyElementsOf(foods);
    }
    @Test void removedImportToolCannotBeCalled() {
        when(model.call(any(Prompt.class))).thenReturn(tool("importRecipe","{\"url\":\"https://example.org/recipe\"}"));
        assertThatThrownBy(() -> agent.search(request(true))).isInstanceOf(AppException.class);
        verifyNoInteractions(workbench);
    }
    Suggestion partialRecipe() {
        var recipe=new SourceRecipe("fixture:lasagnes","Lasagnes de test",new Provenance("PUBLISHED","TheMealDB",null,null,null,null,null),null,
            List.of(new SourceIngredient("Lasagne Sheets","",null,null),new SourceIngredient("Milk","",null,null)),null);
        return new Suggestion(recipe,.5,List.of("Lasagne Sheets"),List.of("Milk"),false);
    }
    @Test void recipeBelow80CanBeSelectedWithAnExplanation() throws Exception {
        when(workbench.search(any())).thenReturn(new SearchResult(List.of(partialRecipe()),List.of(),"test"));
        when(model.call(any(Prompt.class))).thenReturn(tool("searchRecipes",searchArgs()),tool("readRecipe","{\"recipeId\":\"fixture:lasagnes\"}"),
            assessed("fixture:lasagnes","ADAPT"));
        var result=agent.search(request(true));assertThat(result.suggestions()).hasSize(1);
        assertThat(result.suggestions().getFirst().assessment().relevance()).isEqualTo(Relevance.ADAPT);
        assertThat(result.suggestions().getFirst().missingIngredients()).containsExactly("Milk");
    }
    @Test void missingIngredientCannotBeDeclaredReadyEvenIfOnlySeasoning() throws Exception {
        when(workbench.search(any())).thenReturn(new SearchResult(List.of(partialRecipe()),List.of(),"test"));
        when(model.call(any(Prompt.class))).thenReturn(tool("searchRecipes",searchArgs()),tool("readRecipe","{\"recipeId\":\"fixture:lasagnes\"}"),
            answer("fixture:lasagnes"),assessed("fixture:lasagnes","ADAPT"));
        assertThat(agent.search(request(true)).suggestions().getFirst().assessment().relevance()).isEqualTo(Relevance.ADAPT);
        verify(model,times(4)).call(any(Prompt.class));
    }
    @Test void toolLoopIsBounded() throws Exception {
        when(model.call(any(Prompt.class))).thenReturn(tool("searchRecipes",searchArgs()));
        assertThatThrownBy(() -> agent.search(request(false))).isInstanceOfSatisfying(AppException.class,e -> assertThat(e.status()).isEqualTo(HttpStatus.BAD_GATEWAY));
        verify(model,times(6)).call(any(Prompt.class));
    }
    @Test void separateRequestsCannotReuseEachOthersConsultedRecipes() throws Exception {
        when(model.call(any(Prompt.class))).thenReturn(tool("searchRecipes",searchArgs()),tool("readRecipe","{\"recipeId\":\"recipe:verified\"}"),answer("recipe:verified"),answer("recipe:verified"));
        assertThat(agent.search(request(false)).suggestions()).hasSize(1);
        assertThatThrownBy(() -> agent.search(request(false))).isInstanceOf(AppException.class);
    }
}
