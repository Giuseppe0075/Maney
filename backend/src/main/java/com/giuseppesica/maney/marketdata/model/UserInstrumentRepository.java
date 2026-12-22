package com.giuseppesica.maney.marketdata.model;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** Links are owned by their user: every query is scoped by {@code userId}. */
public interface UserInstrumentRepository extends JpaRepository<UserInstrument, Long> {

    @Query("select ui from UserInstrument ui join fetch ui.instrument i"
            + " where ui.userId = :userId and i.id = :instrumentId")
    Optional<UserInstrument> findByUserIdAndInstrumentId(Long userId, Long instrumentId);

    @Query("select count(ui) > 0 from UserInstrument ui where ui.userId = :userId and ui.instrument.id = :instrumentId")
    boolean existsByUserIdAndInstrumentId(Long userId, Long instrumentId);

    /** The user's links with their instruments, by instrument name. */
    @Query("select ui from UserInstrument ui join fetch ui.instrument i where ui.userId = :userId"
            + " order by lower(i.name), i.id")
    List<UserInstrument> findAllByUserId(Long userId);

    @Query("select ui.instrument.isin from UserInstrument ui where ui.userId = :userId")
    List<String> findIsinsByUserId(Long userId);

    @Query("select ui from UserInstrument ui join fetch ui.instrument i"
            + " where ui.userId = :userId and i.id in :instrumentIds")
    List<UserInstrument> findByUserIdAndInstrumentIdIn(Long userId, Collection<Long> instrumentIds);

    /**
     * Takes the transaction-scoped advisory lock of a user and an instrument that trade changes take (see
     * {@code TradeService}), so a removal and a concurrent trade cannot both pass their checks.
     */
    @Query(
            value = "select count(*) from (select pg_advisory_xact_lock(:userKey, :instrumentKey)) l",
            nativeQuery = true)
    long lockTrades(int userKey, int instrumentKey);

    /** The user's trades of the instrument. Native, so this package does not depend on the trade entity. */
    @Query(
            value = "select count(*) from trade t join ledger_transaction lt on lt.id = t.transaction_id"
                    + " where lt.user_id = :userId and t.instrument_id = :instrumentId",
            nativeQuery = true)
    long countTrades(Long userId, Long instrumentId);
}
