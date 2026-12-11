package com.giuseppesica.maney.marketdata.model;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface InstrumentPriceDailyRepository extends JpaRepository<InstrumentPriceDaily, DailyPriceId> {

    Optional<InstrumentPriceDaily> findFirstByInstrumentIdAndPriceDateLessThanEqualOrderByPriceDateDesc(
            Long instrumentId, LocalDate date);

    /** The last close strictly before {@code date}: the previous close of a quote on that date. */
    Optional<InstrumentPriceDaily> findFirstByInstrumentIdAndPriceDateLessThanOrderByPriceDateDesc(
            Long instrumentId, LocalDate date);

    List<InstrumentPriceDaily> findByInstrumentIdOrderByPriceDateAsc(Long instrumentId);

    /** The closes of some instruments between two days (inclusive), for reports that value positions over time. */
    List<InstrumentPriceDaily> findByInstrumentIdInAndPriceDateBetween(
            Collection<Long> instrumentIds, LocalDate from, LocalDate to);

    @Modifying
    @Query("delete from InstrumentPriceDaily p where p.instrumentId = :instrumentId")
    void deleteByInstrumentId(@Param("instrumentId") Long instrumentId);
}
