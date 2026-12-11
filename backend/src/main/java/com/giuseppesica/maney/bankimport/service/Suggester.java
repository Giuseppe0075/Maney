package com.giuseppesica.maney.bankimport.service;

import com.giuseppesica.maney.bankimport.model.RuleMatch;
import com.giuseppesica.maney.bankimport.model.SuggestionSource;
import com.giuseppesica.maney.ledger.model.TransactionKind;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Suggests a kind, a category and the other account of a transfer for a bank row:
 *
 * <ul>
 *   <li>kind: negative → EXPENSE, positive → INCOME; TRANSFER when the text names one of the user's other accounts
 *       (that account is suggested) or is a top-up ("Top-up", "Ricarica", "Giroconto": the account is left to the
 *       user);
 *   <li>category (expenses and incomes only): the first matching rule, in the order given; otherwise the category of
 *       the most recent transaction of the same kind whose note shares the normalized merchant text; otherwise none.
 * </ul>
 */
final class Suggester {

    private static final Pattern TOP_UP = Pattern.compile("(^| )(top up|topup|ricarica|giroconto)( |$)");
    private static final int MIN_SHARED_LENGTH = 3;

    record Rule(Long id, String pattern, RuleMatch match, Long categoryId, TransactionKind kind) {}

    record HistoryEntry(String note, Long categoryId, TransactionKind kind) {}

    record OtherAccount(Long id, String name) {}

    record Suggestion(
            TransactionKind kind, Long categoryId, SuggestionSource source, Long ruleId, Long transferAccountId) {}

    private record CompiledRule(Rule rule, RuleMatcher matcher) {}

    private record Named(Long id, String normalizedName) {}

    private final List<CompiledRule> rules;
    private final Map<TransactionKind, LinkedHashMap<String, Long>> history = new EnumMap<>(TransactionKind.class);
    private final List<Named> accounts;
    private final Map<String, Optional<Long>> historyCache = new HashMap<>();

    /**
     * @param rules in the order they are tried
     * @param history newest first
     * @param otherAccounts the accounts a transfer can go to or come from
     */
    Suggester(List<Rule> rules, List<HistoryEntry> history, List<OtherAccount> otherAccounts) {
        this.rules = rules.stream()
                .map(r -> new CompiledRule(r, new RuleMatcher(r.pattern(), r.match())))
                .toList();
        for (HistoryEntry entry : history) {
            String note = Merchant.normalize(entry.note());
            if (note.length() >= MIN_SHARED_LENGTH) {
                // Padded with spaces, so containment means whole words.
                this.history
                        .computeIfAbsent(entry.kind(), k -> new LinkedHashMap<>())
                        .putIfAbsent(" " + note + " ", entry.categoryId());
            }
        }
        this.accounts = otherAccounts.stream()
                .map(a -> new Named(a.id(), Merchant.normalize(a.name())))
                .filter(a -> a.normalizedName().length() >= MIN_SHARED_LENGTH)
                // The most specific name wins ("Revolut Savings" before "Revolut").
                .sorted(Comparator.comparingInt((Named a) -> a.normalizedName().length())
                        .reversed())
                .toList();
    }

    Suggestion suggest(String description, String counterparty, BigDecimal amount) {
        String text = Merchant.text(description, counterparty);
        String normalized = Merchant.normalize(text);
        for (Named account : accounts) {
            if (Merchant.containsWords(normalized, account.normalizedName())) {
                return new Suggestion(TransactionKind.TRANSFER, null, SuggestionSource.NONE, null, account.id());
            }
        }
        if (TOP_UP.matcher(normalized).find()) {
            return new Suggestion(TransactionKind.TRANSFER, null, SuggestionSource.NONE, null, null);
        }
        TransactionKind kind = amount.signum() < 0 ? TransactionKind.EXPENSE : TransactionKind.INCOME;
        Optional<Rule> rule = matchingRule(description, counterparty, text, kind);
        if (rule.isPresent()) {
            return new Suggestion(
                    kind,
                    rule.get().categoryId(),
                    SuggestionSource.RULE,
                    rule.get().id(),
                    null);
        }
        return fromHistory(Merchant.key(description, counterparty), kind)
                .map(category -> new Suggestion(kind, category, SuggestionSource.HISTORY, null, null))
                .orElseGet(() -> new Suggestion(kind, null, SuggestionSource.NONE, null, null));
    }

    /** The first rule that matches the description, the counterparty or both together, for rows of this kind. */
    private Optional<Rule> matchingRule(String description, String counterparty, String text, TransactionKind kind) {
        for (CompiledRule r : rules) {
            if (r.rule().kind() != null && r.rule().kind() != kind) {
                continue;
            }
            if (matches(r.matcher(), description, counterparty, text)) {
                return Optional.of(r.rule());
            }
        }
        return Optional.empty();
    }

    /** Whether the rule matches the description, the counterparty, or both together. */
    static boolean matches(RuleMatcher matcher, String description, String counterparty) {
        return matches(matcher, description, counterparty, Merchant.text(description, counterparty));
    }

    private static boolean matches(RuleMatcher matcher, String description, String counterparty, String text) {
        List<String> texts = new ArrayList<>(3);
        texts.add(text);
        if (description != null && counterparty != null) {
            texts.add(description);
            texts.add(counterparty);
        }
        return texts.stream().anyMatch(matcher::matches);
    }

    private Optional<Long> fromHistory(String merchant, TransactionKind kind) {
        if (merchant.length() < MIN_SHARED_LENGTH) {
            return Optional.empty();
        }
        return historyCache.computeIfAbsent(kind + "|" + merchant, k -> {
            LinkedHashMap<String, Long> notes = history.get(kind);
            if (notes == null) {
                return Optional.empty();
            }
            // Newest first: the first note that contains the merchant's words, or whose words the merchant contains.
            String padded = " " + merchant + " ";
            for (Map.Entry<String, Long> note : notes.entrySet()) {
                String n = note.getKey();
                if (n.contains(padded) || padded.contains(n)) {
                    return Optional.of(note.getValue());
                }
            }
            return Optional.empty();
        });
    }
}
