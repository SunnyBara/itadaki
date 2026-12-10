package fr.epita.s.soyer.itadaki.service;

import fr.epita.s.soyer.itadaki.api.Estimate;
import org.springframework.stereotype.Component;
import org.springframework.http.HttpStatus;

@Component
public class EstimateValidator {
    public Estimate check(Estimate value) {
        if(value==null || value.dishName()==null || value.dishName().isBlank() || !value.per100g())
            throw new AppException(HttpStatus.BAD_GATEWAY,"Identification incomplète. Précisez le plat ou utilisez une autre photo.");
        if(value.ingredients().stream().anyMatch(i -> i.estimatedGrams()!=null))
            throw new IllegalStateException("Une identification visuelle ne doit pas introduire de grammage.");
        if(value.reference()!=null) {
            Double[] nutrients={value.energyKcal(),value.proteinGrams(),value.carbohydrateGrams(),value.fatGrams()};
            for(Double n:nutrients) if(n==null || !Double.isFinite(n) || n<0)
                throw new IllegalStateException("Référence nutritionnelle incomplète ou invalide.");
        } else if(value.energyKcal()!=null || value.proteinGrams()!=null || value.carbohydrateGrams()!=null || value.fatGrams()!=null)
            throw new IllegalStateException("Des nutriments sans source ne sont pas autorisés.");
        return value;
    }
}
