package com.giuseppesica.maney.marketdata.model;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * A user's link to a shared {@link Instrument}: the instrument is in the user's list, and these are the only settings
 * the user decides about it (docs/shared-instruments.md).
 */
@Entity
@Table(name = "user_instrument")
@Getter
@Setter
@NoArgsConstructor
public class UserInstrument {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "instrument_id", nullable = false, updatable = false)
    private Instrument instrument;

    /** Capital-gains tax rate as a fraction (0.26 = 26%). */
    @Column(name = "tax_rate", nullable = false, precision = 5, scale = 4)
    private BigDecimal taxRate;

    @Enumerated(EnumType.STRING)
    @Column(name = "tax_treatment", nullable = false, length = 10)
    private TaxTreatment taxTreatment;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    public UserInstrument(Long userId, Instrument instrument, BigDecimal taxRate, TaxTreatment taxTreatment) {
        this.userId = userId;
        this.instrument = instrument;
        this.taxRate = taxRate;
        this.taxTreatment = taxTreatment;
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
    }
}
