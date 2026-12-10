package com.giuseppesica.maney.ledger.model;

import jakarta.persistence.*;
import java.math.BigDecimal;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** One account's side of a transaction: a signed amount (negative leaves the account, positive enters it). */
@Entity
@Table(name = "posting")
@Getter
@NoArgsConstructor
public class Posting {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "transaction_id", nullable = false)
    private LedgerTransaction transaction;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "account_id", nullable = false)
    private Account account;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(nullable = false, length = 3)
    private String currency;

    Posting(LedgerTransaction transaction, Account account, BigDecimal amount) {
        this.transaction = transaction;
        this.account = account;
        this.amount = amount;
        this.currency = account.getCurrency();
    }
}
