package com.giuseppesica.maney.bankimport.service;

import com.giuseppesica.maney.bankimport.model.RuleMatch;
import com.giuseppesica.maney.common.exception.BadRequestException;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** A category rule's pattern, ready to be tried on row texts. */
final class RuleMatcher {

    private final RuleMatch match;
    private final String simplified;
    private final String normalized;
    private final Pattern regex;

    RuleMatcher(String pattern, RuleMatch match) {
        this.match = match;
        this.simplified = Merchant.simplify(pattern);
        this.normalized = Merchant.normalize(pattern);
        this.regex = match == RuleMatch.REGEX ? compile(pattern) : null;
    }

    /**
     * @throws BadRequestException if a REGEX pattern is not a valid regular expression
     */
    static Pattern compile(String pattern) {
        try {
            return Pattern.compile(pattern, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        } catch (PatternSyntaxException e) {
            throw new BadRequestException("The pattern is not a valid regular expression: " + e.getDescription());
        }
    }

    /** CONTAINS and EQUALS compare case-insensitively, and also after merchant normalization. */
    boolean matches(String text) {
        return switch (match) {
            case CONTAINS ->
                (!simplified.isEmpty() && Merchant.simplify(text).contains(simplified))
                        || (!normalized.isEmpty() && Merchant.normalize(text).contains(normalized));
            case EQUALS ->
                (!simplified.isEmpty() && Merchant.simplify(text).equals(simplified))
                        || (!normalized.isEmpty() && Merchant.normalize(text).equals(normalized));
            case REGEX -> regex.matcher(text).find();
        };
    }
}
