package com.giuseppesica.maney.marketdata.model;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface InstrumentQuoteRepository extends JpaRepository<InstrumentQuote, Long> {

    List<InstrumentQuote> findByInstrumentIdIn(Collection<Long> instrumentIds);
}
