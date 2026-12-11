package com.giuseppesica.maney.planning.model;

import jakarta.persistence.*;
import java.math.BigDecimal;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Target weight (percent) of an asset class or of an instrument ({@code instrument:<id>}) in the invested part. */
@Entity
@Table(name = "allocation_target")
@Getter
@Setter
@NoArgsConstructor
public class AllocationTarget {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @Column(name = "target_key", nullable = false, length = 40)
    private String key;

    @Column(name = "target_pct", nullable = false, precision = 7, scale = 4)
    private BigDecimal targetPct;

    public AllocationTarget(Long userId, String key, BigDecimal targetPct) {
        this.userId = userId;
        this.key = key;
        this.targetPct = targetPct;
    }
}
