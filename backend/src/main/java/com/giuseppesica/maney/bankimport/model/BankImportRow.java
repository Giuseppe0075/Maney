package com.giuseppesica.maney.bankimport.model;

import com.giuseppesica.maney.ledger.model.TransactionKind;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * A staged bank row. Reached only through its import, which carries the user. References (category, accounts, rule,
 * transactions) are plain ids: they are checked against the user when they are set.
 */
@Entity
@Table(name = "bank_import_row")
@Getter
@Setter
@NoArgsConstructor
public class BankImportRow {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "import_id", nullable = false, updatable = false)
    private BankImport bankImport;

    @Column(name = "row_number", nullable = false)
    private int rowNumber;

    @Column(name = "booked_on", nullable = false)
    private LocalDate bookedOn;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(nullable = false, length = 3)
    private String currency;

    @Column(length = 500)
    private String description;

    private String counterparty;

    @Column(name = "external_id", length = 100)
    private String externalId;

    /** The merchant's type in words (e.g. from the card payment's MCC), when the statement says it. */
    @Column(name = "merchant_category", length = 100)
    private String merchantCategory;

    @Column(nullable = false, length = 64)
    private String fingerprint;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private RowStatus status;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private TransactionKind kind;

    @Column(name = "category_id")
    private Long categoryId;

    @Column(name = "transfer_account_id")
    private Long transferAccountId;

    private String note;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(nullable = false, columnDefinition = "text[]")
    private List<String> tags = new ArrayList<>();

    @Enumerated(EnumType.STRING)
    @Column(name = "suggestion_source", nullable = false, length = 20)
    private SuggestionSource suggestionSource;

    @Column(name = "suggested_rule_id")
    private Long suggestedRuleId;

    /** Jev's probability for the suggested category (0..1); null unless the source is JEV. */
    @Column(name = "suggestion_probability", precision = 5, scale = 4)
    private BigDecimal suggestionProbability;

    /** Jev's probability that any of the user's categories fits the row (0..1); null until Jev answered. */
    @Column(name = "suggestion_fit", precision = 5, scale = 4)
    private BigDecimal suggestionFit;

    /** Jev's next picks, highest first, without the suggested category. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "suggestion_alternatives", nullable = false, columnDefinition = "jsonb")
    private List<SuggestionAlternative> suggestionAlternatives = new ArrayList<>();

    /**
     * Jev answered and was not sure (see JevQuestions.SURE): the transaction this row becomes is never used as an
     * example or as history, whatever the user picks.
     */
    @Column(name = "suggestion_unsure", nullable = false)
    private boolean suggestionUnsure;

    /** The review changed the row's category, kind, transfer account or status: Jev never asks about it again. */
    @Column(name = "user_decided", nullable = false)
    private boolean userDecided;

    @Column(name = "duplicate_of")
    private Long duplicateOf;

    @Column(name = "transaction_id")
    private Long transactionId;

    public BankImportRow(BankImport bankImport) {
        this.bankImport = bankImport;
    }
}
