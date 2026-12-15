package com.giuseppesica.maney.marketdata.model;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface InstrumentQuoteIntradayRepository extends JpaRepository<InstrumentQuoteIntraday, IntradayQuoteId> {

    /** The quotes of some instruments between two instants (inclusive), oldest first. */
    List<InstrumentQuoteIntraday> findByInstrumentIdInAndQuotedAtBetweenOrderByQuotedAtAsc(
            Collection<Long> instrumentIds, Instant from, Instant to);

    List<InstrumentQuoteIntraday> findByInstrumentIdOrderByQuotedAtAsc(Long instrumentId);

    /** Returns how many rows were deleted. */
    @Modifying
    @Query("delete from InstrumentQuoteIntraday q where q.quotedAt < :before")
    int deleteByQuotedAtBefore(@Param("before") Instant before);

    @Modifying
    @Query("delete from InstrumentQuoteIntraday q where q.instrumentId = :instrumentId")
    void deleteByInstrumentId(@Param("instrumentId") Long instrumentId);
}
