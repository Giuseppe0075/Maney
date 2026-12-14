package com.giuseppesica.maney.bankimport.model;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface CategoryRuleRepository extends JpaRepository<CategoryRule, Long> {

    Optional<CategoryRule> findByUserIdAndId(Long userId, Long id);

    /** In the order rules are tried: higher priority first, then the most used. */
    @Query("""
            select r from CategoryRule r join fetch r.category
            where r.userId = :userId
            order by r.priority desc, r.hits desc, r.id""")
    List<CategoryRule> findInOrder(Long userId);
}
