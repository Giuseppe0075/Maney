package com.giuseppesica.maney.planning.model;

import com.giuseppesica.maney.ledger.model.Category;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Monthly budget (EUR) of a top-level category, or of all expenses when {@code category} is null. Months are stored as
 * their first day; {@code toMonth} null means open-ended.
 */
@Entity
@Table(name = "budget")
@Getter
@Setter
@NoArgsConstructor
public class Budget {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "category_id")
    private Category category;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(name = "from_month", nullable = false)
    private LocalDate fromMonth;

    @Column(name = "to_month")
    private LocalDate toMonth;

    @Column(nullable = false)
    private boolean rollover;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public Budget(Long userId) {
        this.userId = userId;
    }

    public YearMonth from() {
        return YearMonth.from(fromMonth);
    }

    /** Null when open-ended. */
    public YearMonth to() {
        return toMonth == null ? null : YearMonth.from(toMonth);
    }

    public boolean covers(YearMonth month) {
        return !month.isBefore(from()) && (toMonth == null || !month.isAfter(to()));
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
        updatedAt = createdAt;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }
}
