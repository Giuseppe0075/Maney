package com.giuseppesica.maney.marketdata.model;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface InstrumentQuoteRepository extends JpaRepository<InstrumentQuote, Long> {

    List<InstrumentQuote> findByInstrumentIdIn(Collection<Long> instrumentIds);

    /** When the most recently fetched quote was received; empty if there is no quote. */
    @Query("select max(q.fetchedAt) from InstrumentQuote q")
    Optional<Instant> newestFetch();
}
