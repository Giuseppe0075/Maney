package com.giuseppesica.maney.marketdata.model;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Closing price of an instrument on one day (today's row follows the latest quote). */
@Entity
@Table(name = "instrument_price_daily")
@IdClass(DailyPriceId.class)
@Getter
@Setter
@NoArgsConstructor
public class InstrumentPriceDaily {

    @Id
    @Column(name = "instrument_id")
    private Long instrumentId;

    @Id
    @Column(name = "price_date")
    private LocalDate priceDate;

    @Column(nullable = false, precision = 19, scale = 6)
    private BigDecimal close;

    @Column(nullable = false, length = 3)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PriceSource source = PriceSource.PROVIDER;

    public InstrumentPriceDaily(Long instrumentId, LocalDate priceDate, BigDecimal close, String currency) {
        this.instrumentId = instrumentId;
        this.priceDate = priceDate;
        this.close = close;
        this.currency = currency;
    }
}
