package com.giuseppesica.maney.ledger.dto;

import java.time.LocalDate;

/** How many counted transactions of the window use the category (itself, not its subcategories) and the latest date. */
public record CategoryUsageResponse(Long categoryId, long count, LocalDate lastUsedOn) {}
