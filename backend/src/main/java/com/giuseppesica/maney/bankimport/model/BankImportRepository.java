package com.giuseppesica.maney.bankimport.model;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface BankImportRepository extends JpaRepository<BankImport, Long> {

    Optional<BankImport> findByUserIdAndId(Long userId, Long id);

    /** Same as {@link #findByUserIdAndId}, locking the row until the transaction ends (review, commit, discard). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from BankImport i where i.userId = :userId and i.id = :id")
    Optional<BankImport> findForUpdate(Long userId, Long id);

    List<BankImport> findByUserIdOrderByUploadedAtDescIdDesc(Long userId);
}
