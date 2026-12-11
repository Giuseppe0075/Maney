package com.giuseppesica.maney.bankimport.model;

import com.giuseppesica.maney.ledger.model.LedgerTransaction;
import com.giuseppesica.maney.ledger.model.TransactionKind;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** Read-only ledger queries the bank import needs for suggestions and duplicate detection. */
public interface LedgerLookupRepository extends Repository<LedgerTransaction, Long> {

    interface AccountPosting {
        Long getTransactionId();

        LocalDate getDate();

        TransactionKind getKind();

        BigDecimal getAmount();
    }

    interface CategorizedNote {
        String getNote();

        Long getCategoryId();

        TransactionKind getKind();
    }

    /** The account's postings dated between {@code from} and {@code to}, with their transaction. */
    @Query("""
            select t.id as transactionId, t.occurredOn as date, t.kind as kind, p.amount as amount
            from Posting p join p.transaction t
            where t.userId = :userId and p.account.id = :accountId and t.occurredOn between :from and :to""")
    List<AccountPosting> findPostings(Long userId, Long accountId, LocalDate from, LocalDate to);

    /** Transactions with a note and a category, newest first: the history category suggestions learn from. */
    @Query("""
            select t.note as note, t.category.id as categoryId, t.kind as kind
            from LedgerTransaction t
            where t.userId = :userId and t.note is not null and t.category is not null and t.kind in :kinds
            order by t.occurredOn desc, t.id desc""")
    List<CategorizedNote> findCategorizedNotes(Long userId, Collection<TransactionKind> kinds);
}
