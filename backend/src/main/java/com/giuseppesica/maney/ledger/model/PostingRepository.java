package com.giuseppesica.maney.ledger.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface PostingRepository extends JpaRepository<Posting, Long> {

    interface AccountBalance {
        Long getAccountId();

        BigDecimal getBalance();
    }

    @Query("""
            select p.account.id as accountId, sum(p.amount) as balance
            from Posting p
            where p.account.userId = :userId
            group by p.account.id""")
    List<AccountBalance> balancesByUser(Long userId);

    @Query("""
            select coalesce(sum(p.amount), 0)
            from Posting p
            where p.account.id = :accountId and p.transaction.occurredOn <= :date""")
    BigDecimal balanceAsOf(Long accountId, LocalDate date);

    @Query("select coalesce(sum(p.amount), 0) from Posting p where p.account.id = :accountId")
    BigDecimal balanceOf(Long accountId);

    boolean existsByAccountId(Long accountId);
}
