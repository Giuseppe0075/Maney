package com.giuseppesica.maney.marketdata.model;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface InstrumentExposureRepository extends JpaRepository<InstrumentExposure, ExposureId> {

    List<InstrumentExposure> findByInstrumentId(Long instrumentId);

    List<InstrumentExposure> findByInstrumentIdIn(Collection<Long> instrumentIds);

    @Modifying(flushAutomatically = true)
    @Query("delete from InstrumentExposure e where e.instrumentId = :instrumentId")
    void deleteByInstrumentId(Long instrumentId);
}
