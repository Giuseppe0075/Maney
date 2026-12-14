package com.giuseppesica.maney.ledger.model;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** A place that holds money. Its balance is not stored: it is the sum of its postings. */
@Entity
@Table(name = "account")
@Getter
@Setter
@NoArgsConstructor
public class Account {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @Column(nullable = false, length = 100)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AccountType type;

    /** ISO 4217 code. */
    @Column(nullable = false, length = 3)
    private String currency;

    @Column(length = 100)
    private String institution;

    private String note;

    /** Upper case without spaces, unique per user; recognises transfers between the user's accounts in statements. */
    @Column(length = 34)
    private String iban;

    @Column(nullable = false)
    private boolean archived;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public Account(Long userId, String name, AccountType type, String currency) {
        this.userId = userId;
        this.name = name;
        this.type = type;
        this.currency = currency;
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
