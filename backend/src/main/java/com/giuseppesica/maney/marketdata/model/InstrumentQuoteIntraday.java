package com.giuseppesica.maney.marketdata.model;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * One stored quote of an instrument, kept for 100 days for the value chart; written with the latest quote by
 * {@link MarketDataUpserts#insertIntradayQuote}.
 */
@Entity
@Table(name = "instrument_quote_intraday")
@IdClass(IntradayQuoteId.class)
@Getter
@Setter
@NoArgsConstructor
public class InstrumentQuoteIntraday {

    @Id
    @Column(name = "instrument_id")
    private Long instrumentId;

    /** Market time of the price. */
    @Id
    @Column(name = "quoted_at")
    private Instant quotedAt;

    @Column(nullable = false, precision = 19, scale = 6)
    private BigDecimal price;

    @Column(nullable = false, length = 3)
    private String currency;
}
