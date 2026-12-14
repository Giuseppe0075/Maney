package com.giuseppesica.maney.ledger.model;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;

public interface TransactionRepository
        extends JpaRepository<LedgerTransaction, Long>, JpaSpecificationExecutor<LedgerTransaction> {

    interface CategoryUsage {
        Long getCategoryId();

        long getUses();

        LocalDate getLastUsedOn();
    }

    interface TradeLink {
        Long getTransactionId();

        Long getTradeId();
    }

    Optional<LedgerTransaction> findByUserIdAndId(Long userId, Long id);

    boolean existsByCategoryId(Long categoryId);

    @Query("select t.importKey from LedgerTransaction t where t.userId = :userId and t.importKey is not null")
    Set<String> findImportKeys(Long userId);

    /** How often each category was used by the user's counted transactions dated in [from, to], most used first. */
    @Query("""
            select t.category.id as categoryId, count(t) as uses, max(t.occurredOn) as lastUsedOn
            from LedgerTransaction t
            where t.userId = :userId and t.counted = true and t.category is not null
              and t.occurredOn between :from and :to
            group by t.category.id
            order by count(t) desc, max(t.occurredOn) desc, t.category.id""")
    List<CategoryUsage> categoryUsage(Long userId, LocalDate from, LocalDate to);

    /**
     * The trades (owned by the investments package) of the given BUY/SELL transactions of the user. Written against
     * the entity name so the ledger does not depend on the investments code that depends on it.
     */
    @Query("""
            select tr.transaction.id as transactionId, tr.id as tradeId
            from Trade tr
            where tr.transaction.userId = :userId and tr.transaction.id in :transactionIds""")
    List<TradeLink> findTradeLinks(Long userId, Collection<Long> transactionIds);
}
