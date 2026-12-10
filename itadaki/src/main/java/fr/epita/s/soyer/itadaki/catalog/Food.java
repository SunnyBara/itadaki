package fr.epita.s.soyer.itadaki.catalog;

import fr.epita.s.soyer.itadaki.api.NutritionModels.FoodView;
import jakarta.persistence.*;

@Entity @Table(name="nutrition_foods")
public class Food {
    @Id @Column(length=80) private String id;
    @Column(length=500,nullable=false) private String name;
    @Column(length=500) private String englishName;
    private String groupCode;
    private Double energyKcal,proteinGrams,carbohydrateGrams,fatGrams;
    private String sourceName,sourceVersion;
    @Column(length=500) private String sourceUrl;
    @Column(length=1500) private String notes;
    protected Food() {}
    public Food(FoodView v) {
        id=v.id();name=v.name();englishName=v.englishName();groupCode=v.groupCode();
        energyKcal=v.energyKcal();proteinGrams=v.proteinGrams();carbohydrateGrams=v.carbohydrateGrams();fatGrams=v.fatGrams();
        sourceName=v.sourceName();sourceVersion=v.sourceVersion();sourceUrl=v.sourceUrl();notes=v.notes();
    }
    public FoodView view() { return new FoodView(id,name,englishName,groupCode,energyKcal,proteinGrams,carbohydrateGrams,fatGrams,sourceName,sourceVersion,sourceUrl,notes); }
}
