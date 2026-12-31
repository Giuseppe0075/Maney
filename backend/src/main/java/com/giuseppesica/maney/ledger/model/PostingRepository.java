package com.giuseppesica.maney.ledger.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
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

    /** Balance of each of the user's accounts that has postings, counting postings dated up to {@code date}. */
    @Query("""
            select p.account.id as accountId, sum(p.amount) as balance
            from Posting p
            where p.account.userId = :userId and p.transaction.occurredOn <= :date
            group by p.account.id""")
    List<AccountBalance> balancesByUserAsOf(Long userId, LocalDate date);

    /** How much one account's balance moved in one calendar month. */
    interface MonthlyChange {
        Long getAccountId();

        Integer getYear();

        Integer getMonth();

        BigDecimal getAmount();
    }

    /** The movement of each of the user's accounts per month, counting postings dated up to {@code date}. */
    @Query("""
            select p.account.id as accountId,
                   extract(year from p.transaction.occurredOn) as year,
                   extract(month from p.transaction.occurredOn) as month,
                   sum(p.amount) as amount
            from Posting p
            where p.account.userId = :userId and p.transaction.occurredOn <= :date
            group by p.account.id, extract(year from p.transaction.occurredOn),
                     extract(month from p.transaction.occurredOn)""")
    List<MonthlyChange> monthlyChangesByUser(Long userId, LocalDate date);

    /** The date of the user's oldest posting; empty when there is none. */
    @Query("select min(p.transaction.occurredOn) from Posting p where p.account.userId = :userId")
    Optional<LocalDate> firstDateByUser(Long userId);

    /**
     * Counted amounts of one kind (income or expense), category, day and currency; {@code categoryId} is null if
     * uncategorized.
     */
    interface CountedAmount {
        TransactionKind getKind();

        Long getCategoryId();

        LocalDate getDate();

        String getCurrency();

        BigDecimal getAmount();
    }

    /** The user's counted postings from {@code from} to {@code to}, summed by kind, category, day and currency. */
    @Query("""
            select t.kind as kind, c.id as categoryId, t.occurredOn as date, p.currency as currency,
                   sum(p.amount) as amount
            from Posting p join p.transaction t left join t.category c
            where t.userId = :userId and p.account.userId = :userId and t.counted = true
              and t.occurredOn between :from and :to
            group by t.kind, c.id, t.occurredOn, p.currency""")
    List<CountedAmount> countedByCategoryAndDay(Long userId, LocalDate from, LocalDate to);

    /** Like {@link #countedByCategoryAndDay}, for the postings on one of the user's accounts only. */
    @Query("""
            select t.kind as kind, c.id as categoryId, t.occurredOn as date, p.currency as currency,
                   sum(p.amount) as amount
            from Posting p join p.transaction t left join t.category c
            where t.userId = :userId and p.account.userId = :userId and p.account.id = :accountId
              and t.counted = true and t.occurredOn between :from and :to
            group by t.kind, c.id, t.occurredOn, p.currency""")
    List<CountedAmount> countedByCategoryAndDayOnAccount(Long userId, Long accountId, LocalDate from, LocalDate to);
}
