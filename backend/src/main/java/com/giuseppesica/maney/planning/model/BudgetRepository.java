package com.giuseppesica.maney.planning.model;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BudgetRepository extends JpaRepository<Budget, Long> {

    Optional<Budget> findByUserIdAndId(Long userId, Long id);

    List<Budget> findByUserId(Long userId);
}
