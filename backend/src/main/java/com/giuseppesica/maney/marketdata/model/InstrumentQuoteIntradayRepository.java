package com.giuseppesica.maney.marketdata.model;

import java.time.Instant;
import java.time.LocalDateTime;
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

    /**
     * The last quote of each instrument in each {@code step} (an ISO duration) between two instants, {@code to} excluded.
     * Steps are counted on the clock of {@code zone} from {@code origin}, so they keep the same times across a change to
     * or from summer time.
     */
    @Query(value = """
                    select distinct on (t.instrument_id, t.step) t.instrument_id, t.quoted_at, t.price, t.currency
                    from (
                        select q.*, date_bin(cast(:step as interval), q.quoted_at at time zone :zone,
                                             cast(:origin as timestamp)) as step
                        from instrument_quote_intraday q
                        where q.instrument_id in (:instrumentIds) and q.quoted_at >= :from and q.quoted_at < :to
                    ) t
                    order by t.instrument_id, t.step, t.quoted_at desc
                    """, nativeQuery = true)
    List<InstrumentQuoteIntraday> findLastOfEachStep(
            @Param("instrumentIds") Collection<Long> instrumentIds,
            @Param("from") Instant from,
            @Param("to") Instant to,
            @Param("step") String step,
            @Param("zone") String zone,
            @Param("origin") LocalDateTime origin);

    List<InstrumentQuoteIntraday> findByInstrumentIdOrderByQuotedAtAsc(Long instrumentId);

    /** Returns how many rows were deleted. */
    @Modifying
    @Query("delete from InstrumentQuoteIntraday q where q.quotedAt < :before")
    int deleteByQuotedAtBefore(@Param("before") Instant before);

    @Modifying
    @Query("delete from InstrumentQuoteIntraday q where q.instrumentId = :instrumentId")
    void deleteByInstrumentId(@Param("instrumentId") Long instrumentId);
}
