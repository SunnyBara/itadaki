package fr.epita.s.soyer.itadaki.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import fr.epita.s.soyer.itadaki.ai.MealAnalyzer;
import fr.epita.s.soyer.itadaki.api.Estimate;
import fr.epita.s.soyer.itadaki.api.ApiModels.*;
import fr.epita.s.soyer.itadaki.api.NutritionModels.*;
import fr.epita.s.soyer.itadaki.catalog.FoodCatalog;
import fr.epita.s.soyer.itadaki.recipes.RecipeWorkbench;
import fr.epita.s.soyer.itadaki.recipes.RecipeModels.*;
import fr.epita.s.soyer.itadaki.domain.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

@Service
public class MealService {
    private final MealRepository meals;
    private final MealAnalyzer analyzer;
    private final PhotoValidator photos;
    private final ObjectMapper json;
    private final TransactionTemplate transactions;
    private final ZoneId zone;
    private final FoodCatalog catalog;
    private final RecipeWorkbench workbench;
    public MealService(MealRepository meals,MealAnalyzer analyzer,PhotoValidator photos,ObjectMapper json,
                       TransactionTemplate transactions,ZoneId zone,FoodCatalog catalog,RecipeWorkbench workbench) {
        this.meals=meals;this.analyzer=analyzer;this.photos=photos;this.json=json;this.transactions=transactions;this.zone=zone;this.catalog=catalog;this.workbench=workbench;
    }
    public MealView create(MultipartFile file,Instant eatenAt) {
        var photo=photos.read(file);
        Instant date=eatenAt==null ? Instant.now() : eatenAt;
        if(date.isAfter(Instant.now().plusSeconds(300)) || date.isBefore(Instant.parse("2000-01-01T00:00:00Z")))
            throw new AppException(HttpStatus.BAD_REQUEST,"Choisissez une date de repas entre 2000 et maintenant.");
        Estimate estimate=analyzer.analyze(photo.bytes(),photo.mimeType(),null,null);
        return transactions.execute(s -> {
            Meal meal=new Meal(photo.bytes(),photo.mimeType(),date);
            append(meal,estimate,analyzer.source(),null);meals.saveAndFlush(meal);return view(meal);
        });
    }
    public MealView get(long id) { return transactions.execute(s -> view(find(id))); }
    public PhotoValidator.Photo photo(long id) { return transactions.execute(s -> { var m=find(id);return new PhotoValidator.Photo(m.getPhoto(),m.getMimeType()); }); }
    public MealPage list(int page,int size) {
        return transactions.execute(s -> {
            var result=meals.findAllByOrderByEatenAtDescIdDesc(PageRequest.of(page,size));
            return new MealPage(result.map(m -> new MealSummary(m.getId(),m.getEatenAt(),photoUrl(m),analysisView(last(m)))).getContent(),result.getTotalElements(),result.getTotalPages(),page,size);
        });
    }
    private record Context(byte[] photo,String mime,int revision,String identity,Double declaredPortion) {}
    public MealView reanalyze(long id,String feedback) {
        Context context=transactions.execute(s -> {
            var m=find(id);var e=decode(last(m).getEstimateJson());
            return new Context(m.getPhoto(),m.getMimeType(),last(m).getRevision(),e.dishName(),e.per100g() ? e.portionGrams() : null);
        });
        Estimate estimate=analyzer.analyze(context.photo(),context.mime(),context.identity(),feedback).withPortion(context.declaredPortion());
        return transactions.execute(s -> {
            Meal m=locked(id);
            if(last(m).getRevision()!=context.revision()) throw new AppException(HttpStatus.CONFLICT,"Ce repas a changé pendant l'analyse. Actualisez et réessayez.");
            append(m,estimate,analyzer.source(),feedback);return view(m);
        });
    }
    public MealView setReference(long id,String referenceId) {
        return transactions.execute(s -> {
            Meal m=locked(id);Estimate old=decode(last(m).getEstimateJson());
            Candidate selected=catalog.getCandidate(referenceId);Reference ref=catalog.reference(referenceId);
            Estimate next=Estimate.sourced(old.dishName(),old.ingredients().stream().map(Estimate.Ingredient::name).toList(),ref,selected.per100g(),
                List.of("Référence choisie par l'utilisateur. La correspondance avec sa recette reste à confirmer."),
                "Composition pour 100 g consultée dans "+ref.sourceName()+" : "+ref.label()+".",old.per100g() ? old.portionGrams() : null).withVisual(null,old.observations());
            append(m,next,"REFERENCE","Référence sélectionnée : "+selected.label());return view(m);
        });
    }
    public MealView useRecipe(long id,RecipeRequest request) {
        return transactions.execute(s -> {
            Meal m=locked(id);Estimate old=decode(last(m).getEstimateJson());
            RecipeDetails recipe=catalog.previewRecipe(request);
            Estimate next=Estimate.sourced(recipe.name(),recipe.reference().components().stream().map(RecipeComponent::foodName).toList(),
                recipe.reference(),recipe.per100g(),List.of("Les données décrivent la recette et le poids final que vous avez renseignés."),
                "Composition pour 100 g calculée à partir des ingrédients de votre recette et de leur référence Ciqual. Poids final après préparation : "+request.preparedWeightGrams()+" g.",old.per100g() ? old.portionGrams() : null).withVisual(old.recipeDraft(),old.observations());
            append(m,next,"RECIPE","Recette renseignée : "+request.name());return view(m);
        });
    }
    public MealView useSourceRecipe(long id,String sourceId) {
        var snapshot=transactions.execute(s -> {Meal m=find(id);return new Object[]{last(m).getRevision(),decode(last(m).getEstimateJson())};});
        Estimate old=(Estimate)snapshot[1];
        Draft draft=workbench.adapt(workbench.source(sourceId),old.observations());
        return transactions.execute(s -> {
            Meal m=locked(id);
            if(last(m).getRevision()!=(Integer)snapshot[0])throw new AppException(HttpStatus.CONFLICT,"Le repas a changé pendant la consultation de recette. Actualisez.");
            append(m,old.withVisual(draft,old.observations()),"RECIPE_SOURCE","Recette de référence consultée : "+draft.name());return view(m);
        });
    }
    public MealView savePersonalRecipe(long id,SaveRequest request) {
        if(!request.confirmed())throw new AppException(HttpStatus.BAD_REQUEST,"Confirmez explicitement la sauvegarde de la recette personnelle.");
        return transactions.execute(s -> {
            Meal m=locked(id);
            if(last(m).getRevision()!=request.analysisRevision())throw new AppException(HttpStatus.CONFLICT,"Le repas a changé depuis la demande de sauvegarde. Relisez la recette puis confirmez à nouveau.");
            Estimate old=decode(last(m).getEstimateJson());RecipeDetails recipe=catalog.saveConfirmed(old,request.name());
            Estimate next=Estimate.sourced(recipe.name(),old.ingredients().stream().map(Estimate.Ingredient::name).toList(),recipe.reference(),recipe.per100g(),old.uncertainties(),
                "Recette personnelle validée, réutilisable avec sa provenance. Les valeurs sont calculées depuis les ingrédients référencés.",old.portionGrams()).withVisual(old.recipeDraft(),old.observations());
            append(m,next,"RECIPE_SAVE","Sauvegarde confirmée de la recette : "+request.name());return view(m);
        });
    }
    public MealView setPortion(long id,Double grams) {
        if(grams!=null && (!Double.isFinite(grams) || grams<0.1 || grams>10000))
            throw new AppException(HttpStatus.BAD_REQUEST,"La portion déclarée doit être comprise entre 0,1 et 10 000 g.");
        return transactions.execute(s -> {
            Meal m=locked(id);Estimate old=decode(last(m).getEstimateJson());
            if(!old.per100g()) throw new AppException(HttpStatus.CONFLICT,"Cette ancienne analyse doit d'abord recevoir une référence pour 100 g.");
            append(m,old.withPortion(grams),"PORTION",grams==null ? "Portion déclarée retirée." : "Portion déclarée par l'utilisateur : "+grams+" g.");return view(m);
        });
    }
    
    public void delete(long id) { transactions.executeWithoutResult(s -> meals.delete(locked(id))); }
  
    public Statistics statistics(LocalDate from,LocalDate to) {
        if(from.isBefore(LocalDate.of(2000,1,1)) || to.isAfter(LocalDate.of(2100,12,31)) || to.isBefore(from) || ChronoUnit.DAYS.between(from,to)>365)
            throw new AppException(HttpStatus.BAD_REQUEST,"Choisissez une période de 366 jours maximum, dans l'ordre chronologique.");
        return transactions.execute(s -> {
            var selected=meals.findByEatenAtGreaterThanEqualAndEatenAtLessThanOrderByEatenAtAsc(from.atStartOfDay(zone).toInstant(),to.plusDays(1).atStartOfDay(zone).toInstant());
            Map<LocalDate,List<Estimate>> days=new LinkedHashMap<>();from.datesUntil(to.plusDays(1)).forEach(d -> days.put(d,new ArrayList<>()));
            for(var meal:selected) days.get(meal.getEatenAt().atZone(zone).toLocalDate()).add(decode(last(meal).getEstimateJson()));
            var totals=days.entrySet().stream().map(e -> daily(e.getKey(),e.getValue())).toList();
            long counted=totals.stream().mapToLong(DailyTotal::countedMeals).sum();
            return new Statistics(from,to,selected.size(),counted,selected.size()-counted,
                round(totals.stream().mapToDouble(DailyTotal::calories).sum()),round(totals.stream().mapToDouble(DailyTotal::proteinGrams).sum()),
                round(totals.stream().mapToDouble(DailyTotal::carbohydrateGrams).sum()),round(totals.stream().mapToDouble(DailyTotal::fatGrams).sum()),totals);
        });
    }
    private DailyTotal daily(LocalDate day,List<Estimate> entries) {
        return new DailyTotal(day,entries.size(),entries.stream().filter(Estimate::counted).count(),
            round(entries.stream().mapToDouble(Estimate::portionCalories).sum()),round(entries.stream().mapToDouble(Estimate::portionProtein).sum()),
            round(entries.stream().mapToDouble(Estimate::portionCarbs).sum()),round(entries.stream().mapToDouble(Estimate::portionFat).sum()));
    }
    private double round(double n) { return Math.round(n*10)/10.0; }
    private Meal find(long id) { return meals.findById(id).orElseThrow(this::notFound); }
    private Meal locked(long id) { return meals.findForUpdate(id).orElseThrow(this::notFound); }
    private AppException notFound() { return new AppException(HttpStatus.NOT_FOUND,"Ce repas n'existe pas ou a été supprimé."); }
    private Analysis last(Meal meal) { return meal.getAnalyses().getLast(); }
    private String photoUrl(Meal meal) { return "/api/meals/"+meal.getId()+"/photo"; }
    private void append(Meal meal,Estimate estimate,String source,String feedback) {
        try {
            meal.addAnalysis(new Analysis(meal,meal.getAnalyses().size()+1,source,feedback,json.writeValueAsString(estimate)));
            if(estimate.reference()!=null && (source.equals("OLLAMA") || source.equals("REFERENCE")))catalog.recordUse(estimate.reference().id());
            if(meal.getId()!=null) meals.saveAndFlush(meal);
        } catch(JsonProcessingException e) { throw new IllegalStateException("Impossible d'enregistrer l'analyse",e); }
    }
    private Estimate decode(String value) {
        try { return json.readValue(value,Estimate.class); }
        catch(JsonProcessingException e) { throw new IllegalStateException("Analyse enregistrée illisible",e); }
    }
    private AnalysisView analysisView(Analysis a) {
        Estimate e=decode(a.getEstimateJson());return new AnalysisView(a.getId(),a.getRevision(),a.getCreatedAt(),a.getSource(),a.getFeedback(),e,e.calories(),e.counted() ? round(e.portionCalories()) : null);
    }
    private MealView view(Meal m) { return new MealView(m.getId(),m.getCreatedAt(),m.getEatenAt(),photoUrl(m),m.getAnalyses().stream().map(this::analysisView).toList()); }
}
