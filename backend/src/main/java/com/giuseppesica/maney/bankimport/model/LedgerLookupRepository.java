package com.giuseppesica.maney.bankimport.model;

import com.giuseppesica.maney.ledger.model.Account;
import com.giuseppesica.maney.ledger.model.LedgerTransaction;
import com.giuseppesica.maney.ledger.model.TransactionKind;
import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import org.springframework.data.jpa.repository.Lock;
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

    interface TransferPosting {
        Long getTransactionId();

        LocalDate getDate();

        /** Signed, on the account asked for. */
        BigDecimal getAmount();

        Long getOtherAccountId();
    }

    /** Transfers touching the account, dated between {@code from} and {@code to}, with their other account. */
    @Query("""
            select t.id as transactionId, t.occurredOn as date, p.amount as amount, o.account.id as otherAccountId
            from Posting p join p.transaction t join t.postings o
            where t.userId = :userId and p.account.id = :accountId and o.account.id <> :accountId
              and t.kind = com.giuseppesica.maney.ledger.model.TransactionKind.TRANSFER
              and t.occurredOn between :from and :to""")
    List<TransferPosting> findTransfers(Long userId, Long accountId, LocalDate from, LocalDate to);

    /**
     * Locks the user's accounts with these ids, in id order, until the transaction ends: commits touching the same
     * accounts run one after the other.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Account a where a.userId = :userId and a.id in :ids order by a.id")
    List<Account> lockAccounts(Long userId, Collection<Long> ids);

    /**
     * Transactions with a note and a category, newest first: the history category suggestions (and Jev's examples)
     * learn from. Transactions created from a bank row Jev was unsure about are left out (docs/jev-suggestions.md,
     * "Unsure rows").
     */
    @Query("""
            select t.note as note, t.category.id as categoryId, t.kind as kind
            from LedgerTransaction t
            where t.userId = :userId and t.note is not null and t.category is not null and t.kind in :kinds
              and not exists (
                  select 1 from BankImportRow r
                  where r.transactionId = t.id and r.bankImport.userId = :userId and r.suggestionUnsure = true)
            order by t.occurredOn desc, t.id desc""")
    List<CategorizedNote> findCategorizedNotes(Long userId, Collection<TransactionKind> kinds);

    interface CategoryUses {
        Long getCategoryId();

        TransactionKind getKind();

        long getUses();
    }

    /** How many of the user's transactions of each kind use each category (the category itself, not its children). */
    @Query("""
            select t.category.id as categoryId, t.kind as kind, count(t) as uses
            from LedgerTransaction t
            where t.userId = :userId and t.category is not null and t.kind in :kinds
            group by t.category.id, t.kind""")
    List<CategoryUses> countCategoryUses(Long userId, Collection<TransactionKind> kinds);

    @Query("select c.id from Category c where c.userId = :userId")
    Set<Long> findCategoryIds(Long userId);
}
