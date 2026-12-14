package com.giuseppesica.maney.planning.model;

import com.giuseppesica.maney.ledger.model.Account;
import com.giuseppesica.maney.ledger.model.Category;
import com.giuseppesica.maney.ledger.model.Tag;
import com.giuseppesica.maney.ledger.model.TransactionKind;
import com.giuseppesica.maney.planning.service.Schedule;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.Set;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * A movement that repeats (docs/phase-6-planning.md). {@code account} is the source of expenses and transfers and the
 * destination of incomes; {@code toAccount} is the destination of transfers.
 */
@Entity
@Table(name = "recurring_template")
@Getter
@Setter
@NoArgsConstructor
public class RecurringTemplate {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @Column(nullable = false, length = 100)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private TransactionKind kind;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "account_id", nullable = false)
    private Account account;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "to_account_id")
    private Account toAccount;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "category_id")
    private Category category;

    private String note;

    @ManyToMany
    @JoinTable(
            name = "recurring_template_tag",
            joinColumns = @JoinColumn(name = "template_id"),
            inverseJoinColumns = @JoinColumn(name = "tag_id"))
    private Set<Tag> tags = new HashSet<>();

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ScheduleType schedule;

    @Column(name = "day_of_month")
    private Integer dayOfMonth;

    /** ISO day of week, 1 = Monday. */
    @Column(name = "day_of_week")
    private Integer dayOfWeek;

    @Column(name = "month_of_year")
    private Integer monthOfYear;

    @Column(name = "interval_months")
    private Integer intervalMonths;

    @Column(name = "start_on", nullable = false)
    private LocalDate startOn;

    @Column(name = "end_on")
    private LocalDate endOn;

    /** The oldest occurrence not handled yet; null when none is left. */
    @Column(name = "next_due_on")
    private LocalDate nextDueOn;

    @Column(name = "auto_post", nullable = false)
    private boolean autoPost;

    @Column(nullable = false)
    private boolean active;

    /** The day it was last paused; null while active. */
    @Column(name = "paused_on")
    private LocalDate pausedOn;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public RecurringTemplate(Long userId) {
        this.userId = userId;
    }

    public Schedule toSchedule() {
        return new Schedule(
                schedule,
                dayOfMonth,
                dayOfWeek == null ? null : DayOfWeek.of(dayOfWeek),
                monthOfYear,
                intervalMonths,
                startOn,
                endOn);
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
