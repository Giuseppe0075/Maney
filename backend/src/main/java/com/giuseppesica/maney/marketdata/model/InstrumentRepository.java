package com.giuseppesica.maney.marketdata.model;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface InstrumentRepository extends JpaRepository<Instrument, Long> {

    Optional<Instrument> findByIsin(String isin);

    List<Instrument> findAllByOrderByNameAsc();

    List<Instrument> findBySymbolIsNotNull();
}
