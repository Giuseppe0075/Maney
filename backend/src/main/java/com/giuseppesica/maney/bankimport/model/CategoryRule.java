package com.giuseppesica.maney.bankimport.model;

import com.giuseppesica.maney.ledger.model.Category;
import com.giuseppesica.maney.ledger.model.TransactionKind;
import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** "Rows whose text matches {@code pattern} go to {@code category}": written by the user or learned in a review. */
@Entity
@Table(name = "category_rule")
@Getter
@Setter
@NoArgsConstructor
public class CategoryRule {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @Column(nullable = false)
    private String pattern;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private RuleMatch match;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "category_id", nullable = false)
    private Category category;

    /** EXPENSE or INCOME; null matches both. */
    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private TransactionKind kind;

    @Column(nullable = false)
    private int priority;

    @Column(nullable = false)
    private int hits;

    @Column(name = "last_used_at")
    private Instant lastUsedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public CategoryRule(Long userId) {
        this.userId = userId;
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
