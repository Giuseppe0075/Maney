package com.giuseppesica.maney.bankimport.model;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BankMappingRepository extends JpaRepository<BankMapping, Long> {

    Optional<BankMapping> findByUserIdAndId(Long userId, Long id);

    List<BankMapping> findByUserIdOrderByNameAsc(Long userId);
}
