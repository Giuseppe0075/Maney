package com.giuseppesica.maney.bankimport.model;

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

    List<BankImportRow> findByBankImportIdOrderByRowNumberAscIdAsc(Long importId);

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

    @Modifying
    @Query("delete from BankImportRow r where r.bankImport.id = :importId")
    void deleteByImportId(Long importId);
}
