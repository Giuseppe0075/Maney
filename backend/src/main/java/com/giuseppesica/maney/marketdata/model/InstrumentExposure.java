package com.giuseppesica.maney.marketdata.model;

import jakarta.persistence.*;
import java.math.BigDecimal;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.springframework.data.domain.Persistable;

/**
 * One country or sector weight (percent) of an instrument. Rows are only ever inserted (an edit replaces them all), so
 * a new row is persisted without the select a merge of an assigned key would do.
 */
@Entity
@Table(name = "instrument_exposure")
@IdClass(ExposureId.class)
@Getter
@NoArgsConstructor
public class InstrumentExposure implements Persistable<ExposureId> {

    @Id
    @Column(name = "instrument_id")
    private Long instrumentId;

    @Id
    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    private ExposureDimension dimension;

    @Id
    @Column(length = 32)
    private String key;

    @Column(nullable = false, precision = 7, scale = 4)
    private BigDecimal weight;

    @Transient
    private boolean persisted;

    public InstrumentExposure(Long instrumentId, ExposureDimension dimension, String key, BigDecimal weight) {
        this.instrumentId = instrumentId;
        this.dimension = dimension;
        this.key = key;
        this.weight = weight;
    }

    @Override
    public ExposureId getId() {
        return new ExposureId(instrumentId, dimension, key);
    }

    @Override
    public boolean isNew() {
        return !persisted;
    }

    @PostLoad
    @PostPersist
    void markPersisted() {
        persisted = true;
    }
}
