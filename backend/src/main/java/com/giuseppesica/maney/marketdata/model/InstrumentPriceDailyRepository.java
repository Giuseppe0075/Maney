package com.giuseppesica.maney.marketdata.model;

import java.time.LocalDate;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface InstrumentPriceDailyRepository extends JpaRepository<InstrumentPriceDaily, DailyPriceId> {

    Optional<InstrumentPriceDaily> findFirstByInstrumentIdAndPriceDateLessThanEqualOrderByPriceDateDesc(
            Long instrumentId, LocalDate date);
}
