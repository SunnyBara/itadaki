package fr.epita.s.soyer.itadaki.domain;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

public interface MealRepository extends JpaRepository<Meal,Long> {
    Page<Meal> findAllByOrderByEatenAtDescIdDesc(Pageable pageable);
    List<Meal> findByEatenAtGreaterThanEqualAndEatenAtLessThanOrderByEatenAtAsc(Instant start, Instant end);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from Meal m where m.id = :id")
    Optional<Meal> findForUpdate(@Param("id") long id);
}
