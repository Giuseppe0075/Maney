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

    /** Date and source of a stored close, for imports deciding whether they may replace it. */
    interface StoredClose {
        LocalDate getPriceDate();

        PriceSource getSource();
    }

    @Query("""
            select p.priceDate as priceDate, p.source as source from InstrumentPriceDaily p
            where p.instrumentId = :instrumentId and p.priceDate between :from and :to""")
    List<StoredClose> findStoredCloses(
            @Param("instrumentId") Long instrumentId, @Param("from") LocalDate from, @Param("to") LocalDate to);

    Optional<InstrumentPriceDaily> findFirstByInstrumentIdAndPriceDateLessThanEqualOrderByPriceDateDesc(
            Long instrumentId, LocalDate date);

    /** The last close strictly before {@code date}: the previous close of a quote on that date. */
    Optional<InstrumentPriceDaily> findFirstByInstrumentIdAndPriceDateLessThanOrderByPriceDateDesc(
            Long instrumentId, LocalDate date);

    List<InstrumentPriceDaily> findByInstrumentIdOrderByPriceDateAsc(Long instrumentId);

    /** The closes of some instruments between two days (inclusive), for reports that value positions over time. */
    List<InstrumentPriceDaily> findByInstrumentIdInAndPriceDateBetween(
            Collection<Long> instrumentIds, LocalDate from, LocalDate to);

    /**
     * Drops the provider's closes; imported ({@code MANUAL}/{@code SHEET}) and justETF ({@code HISTORY}) closes belong
     * to the ISIN and stay.
     */
    @Modifying
    @Query("""
            delete from InstrumentPriceDaily p
            where p.instrumentId = :instrumentId
              and p.source = com.giuseppesica.maney.marketdata.model.PriceSource.PROVIDER""")
    void deleteProviderClosesByInstrumentId(@Param("instrumentId") Long instrumentId);
}
