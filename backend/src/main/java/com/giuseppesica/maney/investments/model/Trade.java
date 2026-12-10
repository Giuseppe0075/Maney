package com.giuseppesica.maney.investments.model;

import com.giuseppesica.maney.ledger.model.LedgerTransaction;
import com.giuseppesica.maney.marketdata.model.Instrument;
import jakarta.persistence.*;
import java.math.BigDecimal;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * A buy or sell of an instrument. The cash side is its ledger transaction (kind BUY/SELL, one posting on the cash
 * account), which also carries the date, the note and the owner.
 */
@Entity
@Table(name = "trade")
@Getter
@NoArgsConstructor
public class Trade {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "transaction_id", nullable = false, updatable = false)
    private LedgerTransaction transaction;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "instrument_id", nullable = false)
    private Instrument instrument;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 4)
    private TradeSide side;

    @Column(nullable = false, precision = 24, scale = 8)
    private BigDecimal quantity;

    /** Gross amount in the cash account's currency, without fees and taxes. */
    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal fees;

    /** Capital-gains tax withheld by the broker (sells only). */
    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal taxes;

    public Trade(LedgerTransaction transaction) {
        this.transaction = transaction;
    }

    public void set(
            Instrument instrument,
            TradeSide side,
            BigDecimal quantity,
            BigDecimal amount,
            BigDecimal fees,
            BigDecimal taxes) {
        this.instrument = instrument;
        this.side = side;
        this.quantity = quantity;
        this.amount = amount;
        this.fees = fees;
        this.taxes = taxes;
    }
}
