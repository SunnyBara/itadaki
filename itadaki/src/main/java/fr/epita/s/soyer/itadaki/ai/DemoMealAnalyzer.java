package fr.epita.s.soyer.itadaki.ai;

import fr.epita.s.soyer.itadaki.api.Estimate;
import fr.epita.s.soyer.itadaki.catalog.FoodCatalog;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component @ConditionalOnProperty(name="itadaki.ai.mode",havingValue="demo")
public class DemoMealAnalyzer implements MealAnalyzer {
    private final FoodCatalog catalog;
    public DemoMealAnalyzer(FoodCatalog catalog) { this.catalog=catalog; }
    @Override public Estimate analyze(byte[] photo,String mime,String history,String feedback) {
        var food=catalog.food("ciqual:2025:36018");
        return Estimate.sourced("Poulet · identification de démonstration",List.of("Poulet (simulation)"),catalog.reference(food.id()),food.nutrients(),
            List.of("La photo n'a pas été analysée. L'identification est fictive, les valeurs Ciqual sont réellement consultées."),
            "MODE DÉMO : identification fixe de poulet. Référence Ciqual pour 100 g ; aucun poids d'assiette n'est supposé.",null);
    }
    @Override public String source() { return "DEMO"; }
}
