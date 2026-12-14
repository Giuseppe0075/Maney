package com.giuseppesica.maney.ledger.model;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AccountRepository extends JpaRepository<Account, Long> {

    Optional<Account> findByUserIdAndId(Long userId, Long id);

    List<Account> findByUserIdOrderByArchivedAscNameAsc(Long userId);

    Optional<Account> findByUserIdAndIban(Long userId, String iban);

    /** Sets the IBAN of an account that has none; 1 if it did, 0 otherwise. Fails on another account's IBAN. */
    @Modifying
    @Query("update Account a set a.iban = :iban where a.userId = :userId and a.id = :id and a.iban is null")
    int setIbanIfNone(@Param("userId") Long userId, @Param("id") Long id, @Param("iban") String iban);
}
