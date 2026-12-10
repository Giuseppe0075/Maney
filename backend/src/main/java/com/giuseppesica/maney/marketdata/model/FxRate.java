package com.giuseppesica.maney.marketdata.model;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** ECB reference rate: {@code rate} units of {@code currency} buy 1 EUR. */
@Entity
@Table(name = "fx_rate")
@IdClass(FxRateId.class)
@Getter
@Setter
@NoArgsConstructor
public class FxRate {

    @Id
    @Column(name = "rate_date")
    private LocalDate rateDate;

    @Id
    @Column(length = 3)
    private String currency;

    @Column(nullable = false, precision = 19, scale = 8)
    private BigDecimal rate;

    public FxRate(LocalDate rateDate, String currency, BigDecimal rate) {
        this.rateDate = rateDate;
        this.currency = currency;
        this.rate = rate;
    }
}
