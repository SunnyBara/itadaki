package fr.epita.s.soyer.itadaki.api;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import jakarta.validation.constraints.*;

public final class ApiModels {
    private ApiModels() {}
    public record Feedback(@NotBlank @Size(max=2000) String message) {}
    public record AnalysisView(long id,int revision,Instant createdAt,String source,String feedback,
        Estimate estimate,Double calories,Double portionCalories) {}
    public record MealView(long id,Instant createdAt,Instant eatenAt,String photoUrl,List<AnalysisView> analyses) {}
    public record MealSummary(long id,Instant eatenAt,String photoUrl,AnalysisView latestAnalysis) {}
    public record MealPage(List<MealSummary> content,long totalElements,int totalPages,int page,int size) {}
    public record DailyTotal(LocalDate date,long mealCount,long countedMeals,double calories,double proteinGrams,double carbohydrateGrams,double fatGrams) {}
    public record Statistics(LocalDate from,LocalDate to,long mealCount,long countedMeals,long unquantifiedMeals,
        double calories,double proteinGrams,double carbohydrateGrams,double fatGrams,List<DailyTotal> days) {}
    public record Configuration(String mode,String model,String timeZone,int maxPhotoMegabytes,String nutritionBasis,int catalogFoods,String catalogSource) {}
}
