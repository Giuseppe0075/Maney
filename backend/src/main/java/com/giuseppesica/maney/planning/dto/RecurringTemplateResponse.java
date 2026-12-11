package com.giuseppesica.maney.planning.dto;

import com.giuseppesica.maney.ledger.model.TransactionKind;
import com.giuseppesica.maney.planning.model.ScheduleType;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;

/** {@code currency} is the account's; {@code nextDueOn} is null when no occurrence is left. */
public record RecurringTemplateResponse(
        Long id,
        String name,
        TransactionKind kind,
        BigDecimal amount,
        String currency,
        Long accountId,
        Long toAccountId,
        Long categoryId,
        String note,
        List<String> tags,
        ScheduleType schedule,
        Integer dayOfMonth,
        DayOfWeek dayOfWeek,
        Integer month,
        Integer intervalMonths,
        LocalDate startOn,
        LocalDate endOn,
        LocalDate nextDueOn,
        boolean autoPost,
        boolean active) {}
