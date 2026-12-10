package com.giuseppesica.maney.ledger.model;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CategoryRepository extends JpaRepository<Category, Long> {

    Optional<Category> findByUserIdAndId(Long userId, Long id);

    List<Category> findByUserId(Long userId);
}
