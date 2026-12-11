package com.giuseppesica.maney.bankimport.model;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BankImportRepository extends JpaRepository<BankImport, Long> {

    Optional<BankImport> findByUserIdAndId(Long userId, Long id);

    List<BankImport> findByUserIdOrderByUploadedAtDescIdDesc(Long userId);
}
