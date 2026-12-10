package com.giuseppesica.maney.ledger.model;

import java.util.Optional;
import java.util.Set;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;

public interface TransactionRepository
        extends JpaRepository<LedgerTransaction, Long>, JpaSpecificationExecutor<LedgerTransaction> {

    Optional<LedgerTransaction> findByUserIdAndId(Long userId, Long id);

    boolean existsByCategoryId(Long categoryId);

    @Query("select t.importKey from LedgerTransaction t where t.userId = :userId and t.importKey is not null")
    Set<String> findImportKeys(Long userId);
}
