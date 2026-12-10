package com.giuseppesica.maney.marketdata.model;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** The latest known price of an instrument, overwritten by every refresh. */
@Entity
@Table(name = "instrument_quote")
@Getter
@Setter
@NoArgsConstructor
public class InstrumentQuote {

    @Id
    @Column(name = "instrument_id")
    private Long instrumentId;

    @Column(nullable = false, precision = 19, scale = 6)
    private BigDecimal price;

    @Column(nullable = false, length = 3)
    private String currency;

    @Column(name = "previous_close", precision = 19, scale = 6)
    private BigDecimal previousClose;

    /** Market time of the price. */
    @Column(name = "quoted_at", nullable = false)
    private Instant quotedAt;

    /** When Maney received it. */
    @Column(name = "fetched_at", nullable = false)
    private Instant fetchedAt;

    @Column(nullable = false, length = 20)
    private String source;

    public InstrumentQuote(Long instrumentId) {
        this.instrumentId = instrumentId;
    }
}
