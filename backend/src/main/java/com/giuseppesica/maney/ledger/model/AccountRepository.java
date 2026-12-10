package com.giuseppesica.maney.ledger.model;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AccountRepository extends JpaRepository<Account, Long> {

    Optional<Account> findByUserIdAndId(Long userId, Long id);

    List<Account> findByUserIdOrderByArchivedAscNameAsc(Long userId);
}
