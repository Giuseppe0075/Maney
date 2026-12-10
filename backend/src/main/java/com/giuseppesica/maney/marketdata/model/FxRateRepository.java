package com.giuseppesica.maney.marketdata.model;

import java.time.LocalDate;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface FxRateRepository extends JpaRepository<FxRate, FxRateId> {

    Optional<FxRate> findFirstByCurrencyAndRateDateLessThanEqualOrderByRateDateDesc(String currency, LocalDate date);

    @Query("select max(r.rateDate) from FxRate r")
    Optional<LocalDate> latestDate();
}
