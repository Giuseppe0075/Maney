package com.giuseppesica.maney.bankimport.model;

import java.math.BigDecimal;

/** One of Jev's next picks for a row: a category of the user and its probability (0..1). */
public record SuggestionAlternative(Long categoryId, BigDecimal probability) {}
