package com.giuseppesica.maney.marketdata.model;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface InstrumentRepository extends JpaRepository<Instrument, Long> {

    Optional<Instrument> findByIsin(String isin);

    boolean existsByIsin(String isin);

    List<Instrument> findAllByOrderByNameAsc();

    List<Instrument> findBySymbolIsNotNull();

    /** Trades of any user on this instrument. Native, so this package does not depend on the trade entity. */
    @Query(value = "select count(*) from trade where instrument_id = :id", nativeQuery = true)
    long countTrades(@Param("id") Long id);

    /** Instruments with a symbol whose price history is still to load, oldest first. */
    @Query("select i.id from Instrument i where i.symbol is not null and i.historyLoadedAt is null order by i.id")
    List<Long> findIdsWithSymbolNeedingHistory();

    /** Instruments whose price history is still to load, oldest first (for providers keyed by ISIN). */
    @Query("select i.id from Instrument i where i.historyLoadedAt is null order by i.id")
    List<Long> findIdsNeedingHistory();
}
