package com.giuseppesica.maney.bankimport.model;

/** How a category rule's pattern is compared with a row's description and counterparty. */
public enum RuleMatch {
    /** The text contains the pattern (case-insensitive, also compared after merchant normalization). */
    CONTAINS,
    /** The text is the pattern (case-insensitive, also compared after merchant normalization). */
    EQUALS,
    /** A Java regular expression found anywhere in the text, case-insensitive. */
    REGEX
}
