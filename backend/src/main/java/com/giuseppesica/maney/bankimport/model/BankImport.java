package com.giuseppesica.maney.bankimport.model;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** One uploaded bank file and its staged rows. */
@Entity
@Table(name = "bank_import")
@Getter
@Setter
@NoArgsConstructor
public class BankImport {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @Column(name = "account_id", nullable = false, updatable = false)
    private Long accountId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private MappingSnapshot mapping;

    @Column(name = "file_name")
    private String fileName;

    @Column(name = "uploaded_at", nullable = false, updatable = false)
    private Instant uploadedAt;

    @Column(name = "committed_at")
    private Instant committedAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private BankImportStatus status;

    @Column(name = "rows_read", nullable = false)
    private int rowsRead;

    @Column(name = "rows_skipped", nullable = false)
    private int rowsSkipped;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private List<RowError> errors = new ArrayList<>();

    @Column(name = "statement_balance", precision = 19, scale = 4)
    private BigDecimal statementBalance;

    @Column(name = "statement_date")
    private LocalDate statementDate;

    public BankImport(Long userId, Long accountId) {
        this.userId = userId;
        this.accountId = accountId;
        this.status = BankImportStatus.REVIEW;
    }

    @PrePersist
    void onCreate() {
        uploadedAt = Instant.now();
    }
}
