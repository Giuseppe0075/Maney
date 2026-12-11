package com.giuseppesica.maney.reporting.model;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** The sheet's own month-end net worth figures (EUR), imported to compare them with what Maney computes. */
@Entity
@Table(name = "net_worth_reference")
@Getter
@NoArgsConstructor
public class NetWorthReference {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    /** First day of the month; the figures are the values at the end of that month. */
    @Column(nullable = false, updatable = false)
    private LocalDate month;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal liquidity;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal investments;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal invested;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal total;

    public NetWorthReference(Long userId, LocalDate month) {
        this.userId = userId;
        this.month = month.withDayOfMonth(1);
    }

    public void set(BigDecimal liquidity, BigDecimal investments, BigDecimal invested, BigDecimal total) {
        this.liquidity = liquidity;
        this.investments = investments;
        this.invested = invested;
        this.total = total;
    }
}
