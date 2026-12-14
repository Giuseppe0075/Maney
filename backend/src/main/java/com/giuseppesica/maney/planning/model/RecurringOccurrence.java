package com.giuseppesica.maney.planning.model;

import jakarta.persistence.*;
import java.time.Instant;
import java.time.LocalDate;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * An occurrence of a template that was handled. {@code transactionId} is null for skipped occurrences and once the
 * user deletes the transaction; the row stays, so the occurrence is never proposed or posted again.
 */
@Entity
@Table(name = "recurring_occurrence")
@Getter
@Setter
@NoArgsConstructor
public class RecurringOccurrence {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "template_id", nullable = false, updatable = false)
    private Long templateId;

    @Column(name = "due_on", nullable = false, updatable = false)
    private LocalDate dueOn;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private OccurrenceStatus status;

    @Column(name = "transaction_id")
    private Long transactionId;

    @Column(name = "handled_at", nullable = false)
    private Instant handledAt;

    public RecurringOccurrence(Long templateId, LocalDate dueOn, OccurrenceStatus status, Long transactionId) {
        this.templateId = templateId;
        this.dueOn = dueOn;
        this.status = status;
        this.transactionId = transactionId;
    }

    @PrePersist
    void onCreate() {
        handledAt = Instant.now();
    }
}
