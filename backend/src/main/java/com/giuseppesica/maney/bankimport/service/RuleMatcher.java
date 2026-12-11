package com.giuseppesica.maney.bankimport.service;

import com.giuseppesica.maney.bankimport.model.RuleMatch;
import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.common.exception.ErrorCode;
import java.time.Duration;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * A category rule's pattern, ready to be tried on row texts. A REGEX sees at most {@value #MAX_REGEX_TEXT} characters
 * and gets {@link #REGEX_BUDGET} per match: a pattern that backtracks for longer throws {@link TooSlowException}.
 */
final class RuleMatcher {

    static final int MAX_REGEX_TEXT = 500;
    static final Duration REGEX_BUDGET = Duration.ofMillis(50);

    /** A REGEX rule ran out of time on a text. */
    static final class TooSlowException extends RuntimeException {
        TooSlowException() {
            super("The regular expression took too long", null, false, false);
        }
    }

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
     * @throws BadRequestException if the pattern is not a valid regular expression, or uses back-references (they can
     *     make matching take exponential time)
     */
    static Pattern compile(String pattern) {
        if (hasBackReference(pattern)) {
            throw new BadRequestException(
                    ErrorCode.RULE_BACKREFERENCE,
                    "Back-references (\\1, \\k<name>) are not allowed in a rule's pattern");
        }
        try {
            return Pattern.compile(pattern, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        } catch (PatternSyntaxException e) {
            throw new BadRequestException(
                    ErrorCode.RULE_INVALID_REGEX,
                    "The pattern is not a valid regular expression: " + e.getDescription());
        }
    }

    static boolean hasBackReference(String pattern) {
        for (int i = 0; i < pattern.length() - 1; i++) {
            if (pattern.charAt(i) == '\\') {
                char next = pattern.charAt(i + 1);
                if ((next >= '1' && next <= '9') || next == 'k') {
                    return true;
                }
                i++; // skip the escaped character, so "\\1" (a backslash, then 1) is fine
            }
        }
        return false;
    }

    /** CONTAINS and EQUALS compare case-insensitively, and also after merchant normalization. */
    boolean matches(MatchText text) {
        return switch (match) {
            case CONTAINS ->
                (!simplified.isEmpty() && text.simplified().contains(simplified))
                        || (!normalized.isEmpty() && text.normalized().contains(normalized));
            case EQUALS ->
                (!simplified.isEmpty() && text.simplified().equals(simplified))
                        || (!normalized.isEmpty() && text.normalized().equals(normalized));
            case REGEX -> {
                String raw = text.raw();
                CharSequence limited = raw.length() > MAX_REGEX_TEXT ? raw.substring(0, MAX_REGEX_TEXT) : raw;
                yield regex.matcher(new Deadline(limited, System.nanoTime() + REGEX_BUDGET.toNanos()))
                        .find();
            }
        };
    }

    boolean matches(String text) {
        return matches(MatchText.of(text));
    }

    /** A text whose reads fail once the deadline has passed, which stops a runaway regular expression. */
    private static final class Deadline implements CharSequence {

        private final CharSequence text;
        private final long deadline;
        private int reads;

        Deadline(CharSequence text, long deadline) {
            this.text = text;
            this.deadline = deadline;
        }

        @Override
        public char charAt(int index) {
            if ((++reads & 0x3FF) == 0 && System.nanoTime() > deadline) {
                throw new TooSlowException();
            }
            return text.charAt(index);
        }

        @Override
        public int length() {
            return text.length();
        }

        @Override
        public CharSequence subSequence(int start, int end) {
            return new Deadline(text.subSequence(start, end), deadline);
        }

        @Override
        public String toString() {
            return text.toString();
        }
    }

    /** A row text with its simplified and normalized forms, computed once. */
    record MatchText(String raw, String simplified, String normalized) {

        static MatchText of(String text) {
            String raw = text == null ? "" : text;
            return new MatchText(raw, Merchant.simplify(raw), Merchant.normalize(raw));
        }
    }
}
