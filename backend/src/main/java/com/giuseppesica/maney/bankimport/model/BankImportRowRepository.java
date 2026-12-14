package com.giuseppesica.maney.bankimport.model;

import com.giuseppesica.maney.ledger.model.TransactionKind;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface BankImportRowRepository extends JpaRepository<BankImportRow, Long> {

    interface PreviousRow {
        String getFingerprint();

        Long getTransactionId();
    }

    interface LinkedTransaction {
        Long getTransactionId();

        Long getAccountId();
    }

    interface StatusCount {
        Long getImportId();

        RowStatus getStatus();

        long getCount();
    }

    interface CategorizedRow {
        String getDescription();

        String getCounterparty();

        Long getCategoryId();

        TransactionKind getKind();
    }

    List<BankImportRow> findByBankImportIdOrderByRowNumberAscIdAsc(Long importId);

    /**
     * The user's committed bank rows whose ledger transaction (of one of {@code kinds}) has a category, with that
     * category and kind, newest transaction first: what Jev learns the user's categories from. Rows Jev was unsure
     * about are left out (docs/jev-suggestions.md, "Unsure rows").
     */
    @Query("""
            select r.description as description, r.counterparty as counterparty, t.category.id as categoryId,
                   t.kind as kind
            from BankImportRow r join LedgerTransaction t on t.id = r.transactionId
            where r.bankImport.userId = :userId and t.userId = :userId and t.category is not null
              and t.kind in :kinds and r.suggestionUnsure = false
            order by t.occurredOn desc, t.id desc""")
    List<CategorizedRow> findCategorizedRows(Long userId, Collection<TransactionKind> kinds);

    /** Rows of the user's other live (in review or committed) imports into the same account. */
    @Query("""
            select r.fingerprint as fingerprint, r.transactionId as transactionId
            from BankImportRow r
            where r.bankImport.userId = :userId and r.bankImport.accountId = :accountId
              and r.bankImport.status <> com.giuseppesica.maney.bankimport.model.BankImportStatus.DISCARDED
              and r.bankImport.id <> :importId""")
    List<PreviousRow> findPreviousRows(Long userId, Long accountId, Long importId);

    /** The ledger transactions the user's bank imports created, with the account each import was for. */
    @Query("""
            select r.transactionId as transactionId, r.bankImport.accountId as accountId
            from BankImportRow r
            where r.bankImport.userId = :userId and r.transactionId is not null""")
    List<LinkedTransaction> findLinked(Long userId);

    @Query("""
            select r.bankImport.id as importId, r.status as status, count(r) as count
            from BankImportRow r
            where r.bankImport.userId = :userId
            group by r.bankImport.id, r.status""")
    List<StatusCount> countByStatus(Long userId);

    /**
     * Transfer rows into {@code accountId}, still to be committed (pending or accepted), in the user's other imports in
     * review: possible other sides of this account's rows.
     */
    @Query("""
            select r from BankImportRow r join fetch r.bankImport i
            where i.userId = :userId and i.id <> :importId and i.accountId <> :accountId
              and i.status = com.giuseppesica.maney.bankimport.model.BankImportStatus.REVIEW
              and r.kind = com.giuseppesica.maney.ledger.model.TransactionKind.TRANSFER
              and r.status in (com.giuseppesica.maney.bankimport.model.RowStatus.PENDING,
                               com.giuseppesica.maney.bankimport.model.RowStatus.ACCEPTED)
              and r.transferAccountId = :accountId""")
    List<BankImportRow> findOpenTransfersInto(Long userId, Long importId, Long accountId);

    @Modifying
    @Query("delete from BankImportRow r where r.bankImport.id = :importId")
    void deleteByImportId(Long importId);
}
