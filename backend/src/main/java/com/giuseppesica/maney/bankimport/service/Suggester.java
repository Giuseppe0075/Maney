package com.giuseppesica.maney.bankimport.service;

import com.giuseppesica.maney.bankimport.model.RuleMatch;
import com.giuseppesica.maney.bankimport.model.SuggestionSource;
import com.giuseppesica.maney.bankimport.service.RuleMatcher.MatchText;
import com.giuseppesica.maney.common.Iban;
import com.giuseppesica.maney.ledger.model.TransactionKind;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Suggests a kind, a category and the other account of a transfer for a bank row:
 *
 * <ol>
 *   <li>TRANSFER to one of the user's other accounts when the counterparty's IBAN (or an IBAN in the description) is
 *       that account's;
 *   <li>TRANSFER to one of the user's other accounts when the text names it;
 *   <li>the first matching rule, in the order given (the kind by the sign: negative → EXPENSE, positive → INCOME; a
 *       rule with a kind only matches that kind), with its category;
 *   <li>TRANSFER with no account (left to the user) for a top-up: "Top-up", "Ricarica", "Giroconto", or the statement
 *       says so;
 *   <li>otherwise the kind by the sign, with the category of the most recent transaction of the same kind whose note
 *       shares the normalized merchant text, or none.
 * </ol>
 *
 * A REGEX rule that runs out of time ({@link RuleMatcher.TooSlowException}) counts as no match and is not tried again
 * for this import; {@link #slowRules()} reports it.
 */
final class Suggester {

    private static final Pattern TOP_UP = Pattern.compile("(^| )(top up|topup|ricarica|giroconto)( |$)");
    private static final int MIN_SHARED_LENGTH = 3;

    record Rule(Long id, String pattern, RuleMatch match, Long categoryId, TransactionKind kind) {}

    record HistoryEntry(String note, Long categoryId, TransactionKind kind) {}

    /** {@code iban} normalized (upper case, no spaces), or null. */
    record OtherAccount(Long id, String name, String iban) {

        OtherAccount(Long id, String name) {
            this(id, name, null);
        }
    }

    record Suggestion(
            TransactionKind kind, Long categoryId, SuggestionSource source, Long ruleId, Long transferAccountId) {}

    /** A rule that took too long, on the first row ({@code row}) where it did. */
    record SlowRule(Rule rule, long row) {}

    private record CompiledRule(Rule rule, RuleMatcher matcher) {}

    private record Named(Long id, String normalizedName) {}

    private final List<CompiledRule> rules;
    private final Map<TransactionKind, LinkedHashMap<String, Long>> history = new EnumMap<>(TransactionKind.class);
    private final List<Named> accounts;
    private final Map<String, Long> accountsByIban = new HashMap<>();
    private final Map<String, Optional<Long>> historyCache = new HashMap<>();
    private final Set<Long> disabled = new HashSet<>();
    private final List<SlowRule> slowRules = new ArrayList<>();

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
        for (OtherAccount a : otherAccounts) {
            if (a.iban() != null) {
                accountsByIban.putIfAbsent(a.iban(), a.id());
            }
        }
    }

    Suggestion suggest(String description, String counterparty, BigDecimal amount) {
        return suggest(0, description, counterparty, amount);
    }

    /** {@code row} only names the row in {@link #slowRules()}. */
    Suggestion suggest(long row, String description, String counterparty, BigDecimal amount) {
        return suggest(row, description, counterparty, null, amount, null);
    }

    /**
     * {@code row} only names the row in {@link #slowRules()}; {@code counterpartyIban} normalized or null;
     * {@code kindHint} TRANSFER when the statement says the row is a top-up or a move between own accounts.
     */
    Suggestion suggest(
            long row,
            String description,
            String counterparty,
            String counterpartyIban,
            BigDecimal amount,
            StatementRow.KindHint kindHint) {
        Long byIban = ownAccountByIban(counterpartyIban, description);
        if (byIban != null) {
            return new Suggestion(TransactionKind.TRANSFER, null, SuggestionSource.NONE, null, byIban);
        }
        List<MatchText> texts = texts(description, counterparty);
        String normalized = texts.getFirst().normalized();
        for (Named account : accounts) {
            if (Merchant.containsWords(normalized, account.normalizedName())) {
                return new Suggestion(TransactionKind.TRANSFER, null, SuggestionSource.NONE, null, account.id());
            }
        }
        TransactionKind kind = amount.signum() < 0 ? TransactionKind.EXPENSE : TransactionKind.INCOME;
        // A rule the user saved beats the statement's hint: e.g. a "Ricarica" they file as income.
        Optional<Rule> rule = matchingRule(row, texts, kind);
        if (rule.isPresent()) {
            return new Suggestion(
                    kind,
                    rule.get().categoryId(),
                    SuggestionSource.RULE,
                    rule.get().id(),
                    null);
        }
        if (kindHint == StatementRow.KindHint.TRANSFER
                || TOP_UP.matcher(normalized).find()) {
            return new Suggestion(TransactionKind.TRANSFER, null, SuggestionSource.NONE, null, null);
        }
        return fromHistory(Merchant.key(description, counterparty), kind)
                .map(category -> new Suggestion(kind, category, SuggestionSource.HISTORY, null, null))
                .orElseGet(() -> new Suggestion(kind, null, SuggestionSource.NONE, null, null));
    }

    /** The other account whose IBAN is the counterparty's, or one written in the description; null if none. */
    private Long ownAccountByIban(String counterpartyIban, String description) {
        if (accountsByIban.isEmpty()) {
            return null;
        }
        if (counterpartyIban != null && accountsByIban.containsKey(counterpartyIban)) {
            return accountsByIban.get(counterpartyIban);
        }
        for (String iban : Iban.findIn(description)) {
            if (accountsByIban.containsKey(iban)) {
                return accountsByIban.get(iban);
            }
        }
        return null;
    }

    List<SlowRule> slowRules() {
        return List.copyOf(slowRules);
    }

    private Optional<Rule> matchingRule(long row, List<MatchText> texts, TransactionKind kind) {
        for (CompiledRule r : rules) {
            if ((r.rule().kind() != null && r.rule().kind() != kind)
                    || disabled.contains(r.rule().id())) {
                continue;
            }
            try {
                if (matches(r.matcher(), texts)) {
                    return Optional.of(r.rule());
                }
            } catch (RuleMatcher.TooSlowException e) {
                disabled.add(r.rule().id());
                slowRules.add(new SlowRule(r.rule(), row));
            }
        }
        return Optional.empty();
    }

    /**
     * The texts a rule is tried on: description and counterparty together (always first), then each alone when both
     * are present.
     */
    static List<MatchText> texts(String description, String counterparty) {
        List<MatchText> texts = new ArrayList<>(3);
        texts.add(MatchText.of(Merchant.text(description, counterparty)));
        if (description != null && counterparty != null) {
            texts.add(MatchText.of(description));
            texts.add(MatchText.of(counterparty));
        }
        return texts;
    }

    /**
     * Whether the rule matches any of the texts.
     *
     * @throws RuleMatcher.TooSlowException if a REGEX rule runs out of time
     */
    static boolean matches(RuleMatcher matcher, List<MatchText> texts) {
        for (MatchText text : texts) {
            if (matcher.matches(text)) {
                return true;
            }
        }
        return false;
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
