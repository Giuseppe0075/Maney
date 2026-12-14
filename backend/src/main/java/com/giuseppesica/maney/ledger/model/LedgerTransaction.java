package com.giuseppesica.maney.ledger.model;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * An expense, income, transfer or adjustment. The money side lives in its postings: one posting for expenses,
 * incomes and adjustments, two (out of one account, into another) for transfers.
 */
@Entity
@Table(name = "ledger_transaction")
@Getter
@Setter
@NoArgsConstructor
public class LedgerTransaction {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @Column(name = "occurred_on", nullable = false)
    private LocalDate occurredOn;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private TransactionKind kind;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "category_id")
    private Category category;

    private String note;

    /** Whether it counts as income/expense in reports. */
    @Column(nullable = false)
    private boolean counted;

    @Column(name = "import_key", length = 64, updatable = false)
    private String importKey;

    /** Prefix of the import keys of transactions created from recurring templates (the planning package). */
    public static final String RECURRING_KEY_PREFIX = "recurring|";

    @OneToMany(mappedBy = "transaction", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("id")
    private List<Posting> postings = new ArrayList<>();

    @ManyToMany
    @JoinTable(
            name = "transaction_tag",
            joinColumns = @JoinColumn(name = "transaction_id"),
            inverseJoinColumns = @JoinColumn(name = "tag_id"))
    private Set<Tag> tags = new HashSet<>();

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** Created from a recurring template rather than imported. */
    public boolean isRecurring() {
        return importKey != null && importKey.startsWith(RECURRING_KEY_PREFIX);
    }

    public LedgerTransaction(Long userId) {
        this.userId = userId;
    }

    /**
     * Replaces the postings: {@code amount} (positive) leaves {@code from} and enters {@code to}; either may be
     * null for one-sided kinds.
     */
    public void setMoney(BigDecimal amount, Account from, Account to) {
        postings.clear();
        if (from != null) {
            postings.add(new Posting(this, from, amount.negate()));
        }
        if (to != null) {
            postings.add(new Posting(this, to, amount));
        }
    }

    public Optional<Posting> outgoing() {
        return postings.stream().filter(p -> p.getAmount().signum() < 0).findFirst();
    }

    public Optional<Posting> incoming() {
        return postings.stream().filter(p -> p.getAmount().signum() > 0).findFirst();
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
