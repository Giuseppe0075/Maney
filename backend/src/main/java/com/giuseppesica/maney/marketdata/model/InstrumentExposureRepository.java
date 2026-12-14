package com.giuseppesica.maney.marketdata.model;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface InstrumentExposureRepository extends JpaRepository<InstrumentExposure, ExposureId> {

    List<InstrumentExposure> findByInstrumentId(Long instrumentId);

    List<InstrumentExposure> findByInstrumentIdIn(Collection<Long> instrumentIds);

    @Query("select new com.giuseppesica.maney.marketdata.model.ExposureValue(e.dimension, e.key, e.weight)"
            + " from InstrumentExposure e where e.instrumentId = :instrumentId")
    List<ExposureValue> findValuesByInstrumentId(Long instrumentId);

    @Modifying(flushAutomatically = true)
    @Query("delete from InstrumentExposure e where e.instrumentId = :instrumentId")
    void deleteByInstrumentId(Long instrumentId);

    @Modifying(flushAutomatically = true)
    @Query("delete from InstrumentExposure e where e.instrumentId = :instrumentId and e.dimension = :dimension")
    void deleteByInstrumentIdAndDimension(Long instrumentId, ExposureDimension dimension);
}
