package fr.epita.s.soyer.itadaki.catalog;

import fr.epita.s.soyer.itadaki.api.NutritionModels.*;
import org.springframework.stereotype.Component;
import java.util.List;

/** Consultations nutritionnelles exécutées par Java après la vision ; pas des outils natifs du modèle. */
@Component
public class NutritionTools {
    private final FoodCatalog catalog;
    public NutritionTools(FoodCatalog catalog) { this.catalog=catalog; }
    public List<Candidate> searchNutritionReferences(String query) { return catalog.search(query,30); }
    public Candidate getNutritionReference(String id) { return catalog.getCandidate(id); }
}
