package com.giuseppesica.maney.planning.model;

import jakarta.persistence.*;
import java.math.BigDecimal;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Allocation settings of a user: the cash (EUR) to keep out of the investments, if any. */
@Entity
@Table(name = "allocation_setting")
@Getter
@Setter
@NoArgsConstructor
public class AllocationSetting {

    @Id
    @Column(name = "user_id")
    private Long userId;

    @Column(name = "liquidity_target", precision = 19, scale = 4)
    private BigDecimal liquidityTarget;

    public AllocationSetting(Long userId) {
        this.userId = userId;
    }
}
