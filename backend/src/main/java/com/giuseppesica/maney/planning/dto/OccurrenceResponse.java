package com.giuseppesica.maney.planning.dto;

import com.giuseppesica.maney.planning.model.OccurrenceStatus;
import java.time.LocalDate;

/**
 * A handled occurrence. {@code transactionId} is null when skipped or when the transaction was deleted;
 * {@code nextDueOn} is the template's next unhandled occurrence.
 */
public record OccurrenceResponse(
        Long templateId, LocalDate dueOn, OccurrenceStatus status, Long transactionId, LocalDate nextDueOn) {}
