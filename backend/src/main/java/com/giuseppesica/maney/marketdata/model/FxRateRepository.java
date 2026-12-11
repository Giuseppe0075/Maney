package com.giuseppesica.maney.marketdata.model;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface FxRateRepository extends JpaRepository<FxRate, FxRateId> {

    Optional<FxRate> findFirstByCurrencyAndRateDateLessThanEqualOrderByRateDateDesc(String currency, LocalDate date);

    List<FxRate> findByCurrencyInAndRateDateBetween(Collection<String> currencies, LocalDate from, LocalDate to);

    @Query("select max(r.rateDate) from FxRate r")
    Optional<LocalDate> latestDate();
}
