package com.giuseppesica.maney.bankimport.model;

/** Where a row's suggested category came from. */
public enum SuggestionSource {
    RULE,
    HISTORY,
    /** TypeSafe's Jev (docs/jev-suggestions.md). */
    JEV,
    NONE
}
