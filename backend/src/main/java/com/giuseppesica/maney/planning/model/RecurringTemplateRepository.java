package com.giuseppesica.maney.planning.model;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface RecurringTemplateRepository extends JpaRepository<RecurringTemplate, Long> {

    Optional<RecurringTemplate> findByUserIdAndId(Long userId, Long id);

    List<RecurringTemplate> findByUserId(Long userId);

    /** Active templates with an occurrence due on or before {@code date}. */
    @Query("""
            select t from RecurringTemplate t
            where t.userId = :userId and t.active = true and t.nextDueOn is not null and t.nextDueOn <= :date""")
    List<RecurringTemplate> findDue(Long userId, LocalDate date);

    /**
     * Takes a transaction-scoped advisory lock (see RecurringService). The single-bigint key space is separate from the
     * two-int one the trades use. The {@code count} wraps the void function so the query has a result.
     */
    @Query(value = "select count(*) from (select pg_advisory_xact_lock(:key)) l", nativeQuery = true)
    long lock(long key);
}
