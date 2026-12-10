package com.giuseppesica.maney.investments.model;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;

/** Trades are owned through their ledger transaction: every query is scoped by its {@code userId}. */
public interface TradeRepository extends JpaRepository<Trade, Long>, JpaSpecificationExecutor<Trade> {

    @Query("select t from Trade t join fetch t.transaction tx where tx.userId = :userId and t.id = :id")
    Optional<Trade> findByUserIdAndId(Long userId, Long id);

    /** The user's trades of one instrument in the order they apply: date, then id. */
    @Query("""
            select t from Trade t join fetch t.transaction tx
            where tx.userId = :userId and t.instrument.id = :instrumentId
            order by tx.occurredOn, t.id""")
    List<Trade> findHistory(Long userId, Long instrumentId);

    /** All the user's trades with their instruments, in the order they apply: date, then id. */
    @Query("""
            select t from Trade t join fetch t.transaction tx join fetch t.instrument
            where tx.userId = :userId
            order by tx.occurredOn, t.id""")
    List<Trade> findAllByUserId(Long userId);

    /**
     * Takes the transaction-scoped advisory lock of a user and an instrument (see TradeService). The {@code count}
     * wraps the void function so the query has a result.
     */
    @Query(
            value = "select count(*) from (select pg_advisory_xact_lock(:userKey, :instrumentKey)) l",
            nativeQuery = true)
    long lockInstrument(int userKey, int instrumentKey);
}
