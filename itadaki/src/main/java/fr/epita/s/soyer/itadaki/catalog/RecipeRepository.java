package fr.epita.s.soyer.itadaki.catalog;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;
import java.util.List;
public interface RecipeRepository extends JpaRepository<SavedRecipe,String> {Optional<SavedRecipe> findByFingerprint(String fingerprint);
    List<SavedRecipe> findByDishFamilyOrderByUseCountDesc(String dishFamily);}
