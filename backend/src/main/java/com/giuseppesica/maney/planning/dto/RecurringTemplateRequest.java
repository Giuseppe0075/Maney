package com.giuseppesica.maney.planning.dto;

import com.giuseppesica.maney.ledger.model.TransactionKind;
import com.giuseppesica.maney.planning.model.ScheduleType;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;

/**
 * {@code kind} is EXPENSE, INCOME or TRANSFER. {@code accountId} is the source of expenses and transfers and the
 * destination of incomes; {@code toAccountId} is set only for transfers.
 *
 * <p>Schedule fields: MONTHLY uses {@code dayOfMonth}; WEEKLY {@code dayOfWeek}; YEARLY {@code month} and
 * {@code dayOfMonth}; EVERY_N_MONTHS {@code intervalMonths} and {@code dayOfMonth} (counted from the month of
 * {@code startOn}). The others are ignored. {@code autoPost} and {@code active} keep their current value when null
 * (false and true for a new template).
 */
public record RecurringTemplateRequest(
        @NotBlank @Size(max = 100) String name,
        @NotNull TransactionKind kind,

        @NotNull @Positive @Digits(integer = 15, fraction = 2)
        BigDecimal amount,

        @NotNull Long accountId,
        Long toAccountId,
        Long categoryId,
        @Size(max = 255) String note,
        @Size(max = 20) List<@NotBlank @Size(max = 50) String> tags,
        @NotNull ScheduleType schedule,

        @Min(1) @Max(31) Integer dayOfMonth,

        DayOfWeek dayOfWeek,

        @Min(1) @Max(12) Integer month,

        @Min(1) @Max(120) Integer intervalMonths,

        @NotNull LocalDate startOn,
        LocalDate endOn,
        Boolean autoPost,
        Boolean active) {}
