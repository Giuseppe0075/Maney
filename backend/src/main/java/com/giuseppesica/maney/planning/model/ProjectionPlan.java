package com.giuseppesica.maney.planning.model;

import jakarta.persistence.*;
import java.math.BigDecimal;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** What a user assumes about the future in the net worth projection. Amounts are in EUR. */
@Entity
@Table(name = "projection_plan")
@Getter
@Setter
@NoArgsConstructor
public class ProjectionPlan {

    @Id
    @Column(name = "user_id")
    private Long userId;

    /** Set aside each month; null for the usual amount, taken from the movements. */
    @Column(precision = 19, scale = 4)
    private BigDecimal monthly;

    /** Yearly growth of the investments, in percent. */
    @Column(name = "growth_pct", nullable = false, precision = 5, scale = 2)
    private BigDecimal growthPct;

    @Column(nullable = false)
    private int years;

    /** The net worth to reach, if any. */
    @Column(precision = 19, scale = 4)
    private BigDecimal goal;

    public ProjectionPlan(Long userId) {
        this.userId = userId;
    }
}
