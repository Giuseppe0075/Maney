package com.giuseppesica.maney.bankimport.service;

import com.giuseppesica.maney.bankimport.model.SuggestionAlternative;
import com.giuseppesica.maney.bankimport.model.SuggestionSource;
import com.giuseppesica.maney.common.Money;
import com.giuseppesica.maney.ledger.model.TransactionKind;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Everything about what Maney asks Jev and how it reads the answers (docs/jev-suggestions.md): the wording, the
 * options (the user's categories with their hints and examples), the state of one bank row, and the thresholds of the
 * truth table. Pure: no I/O.
 */
public final class JevQuestions {

    static final String CATEGORY = "category";
    static final String FITS = "fits";

    /** The transaction state's key for the merchant's type (from the card payment's MCC). */
    static final String MERCHANT_TYPE = "merchant_type";

    static final String CATEGORY_INSTRUCTIONS = "Which of my categories does `transaction` belong to?";
    static final String FITS_INSTRUCTIONS = "Does `transaction` belong to one of my categories?";
    static final String FITS_TRUE = "One of my categories is for this kind of spending or income";
    static final String FITS_FALSE = "None of my categories is for this kind of spending or income";

    /** From this "fits" probability on, one of the categories fits (the Noul reads as yes). */
    static final double FIT_YES = 0.70;
    /** Below this probability the top choice is only a guess, not a suggestion. */
    static final double MIN_TOP_PROBABILITY = 0.35;
    /**
     * A row is sure only with "fits" at least {@value #FIT_YES} and the top choice at least this; any other answered row
     * is unsure (highlighted, and never learned from: see docs/jev-suggestions.md, "Unsure rows").
     */
    static final double SURE = 0.70;
    /** Picks below this probability are not kept as alternatives. */
    static final double MIN_ALTERNATIVE = 0.05;

    static final int MAX_ALTERNATIVES = 3;
    /** The API's limit on a Choice's options. */
    static final int MAX_OPTIONS = 255;

    static final int MAX_EXAMPLES = 5;
    static final int MAX_EXAMPLE_LENGTH = 80;
    static final int MAX_DESCRIPTION = 300;

    private JevQuestions() {}

    /** A category of the user; {@code parentId} null for a top-level one. */
    record CategoryInfo(Long id, String name, Long parentId, String hint) {}

    /** How many transactions of {@code kind} use the category. */
    record Usage(Long categoryId, TransactionKind kind, long count) {}

    /** A text filed under the category by a transaction of {@code kind}; examples are given most wanted first. */
    record Example(Long categoryId, TransactionKind kind, String text) {}

    /** The options of a Choice: label → category id, in the order offered, and the criteria sent. */
    record Options(Map<String, Long> ids, Map<String, Object> criteria) {

        boolean isEmpty() {
            return ids.isEmpty();
        }
    }

    /**
     * The row as Jev sees it. {@code kind} is EXPENSE or INCOME; {@code merchantType} the merchant's type in words when
     * the statement says it (e.g. from a card payment's MCC), else null.
     */
    record Row(
            String description,
            String counterparty,
            BigDecimal amount,
            String currency,
            TransactionKind kind,
            String merchantType) {

        Row(String description, String counterparty, BigDecimal amount, String currency, TransactionKind kind) {
            this(description, counterparty, amount, currency, kind, null);
        }
    }

    /**
     * What a row gets from Jev's answer: a category (source JEV) or none (source NONE), the probability of the
     * suggested category (null without one), the "fits" probability, the alternatives, and whether Jev was unsure.
     */
    record Outcome(
            Long categoryId,
            SuggestionSource source,
            BigDecimal probability,
            BigDecimal fit,
            List<SuggestionAlternative> alternatives,
            boolean unsure) {}

    // --- Options ---

    /**
     * The display name of every category: its name, or {@code Parent / Name} for a subcategory. Labels that would be
     * equal (ignoring case) get {@code (2)}, {@code (3)}... in category id order, so they stay stable.
     */
    static Map<Long, String> labels(List<CategoryInfo> categories) {
        Map<Long, CategoryInfo> byId = new HashMap<>();
        categories.forEach(c -> byId.put(c.id(), c));
        Map<Long, String> labels = new LinkedHashMap<>();
        Set<String> taken = new HashSet<>();
        categories.stream().sorted(Comparator.comparing(CategoryInfo::id)).forEach(c -> {
            CategoryInfo parent = c.parentId() == null ? null : byId.get(c.parentId());
            String base = parent == null ? c.name() : parent.name() + " / " + c.name();
            String label = base;
            for (int n = 2; !taken.add(label.toLowerCase(Locale.ROOT)); n++) {
                label = base + " (" + n + ")";
            }
            labels.put(c.id(), label);
        });
        return labels;
    }

    /**
     * The options for a row of {@code kind}: every category except those used only by transactions of the other kind
     * (unused categories are offered to both), most used for {@code kind} first, then by label; at most
     * {@value #MAX_OPTIONS} (the least used are dropped). Each option's value has {@code what} (the hint) and
     * {@code examples} when there are any, or is null.
     */
    static Options options(
            List<CategoryInfo> categories, List<Usage> usage, List<Example> examples, TransactionKind kind) {
        TransactionKind other = kind == TransactionKind.EXPENSE ? TransactionKind.INCOME : TransactionKind.EXPENSE;
        Map<Long, Long> usedFor = new HashMap<>();
        Map<Long, Long> usedForOther = new HashMap<>();
        for (Usage u : usage) {
            if (u.kind() == kind) {
                usedFor.merge(u.categoryId(), u.count(), Long::sum);
            } else if (u.kind() == other) {
                usedForOther.merge(u.categoryId(), u.count(), Long::sum);
            }
        }
        Map<Long, String> labels = labels(categories);
        Map<Long, List<String>> examplesById = examples(examples, kind);
        List<CategoryInfo> offered = categories.stream()
                .filter(c -> usedFor.getOrDefault(c.id(), 0L) > 0 || usedForOther.getOrDefault(c.id(), 0L) == 0)
                .sorted(Comparator.comparing((CategoryInfo c) -> usedFor.getOrDefault(c.id(), 0L))
                        .reversed()
                        .thenComparing(c -> labels.get(c.id()).toLowerCase(Locale.ROOT))
                        .thenComparing(CategoryInfo::id))
                .limit(MAX_OPTIONS)
                .toList();
        Map<String, Long> ids = new LinkedHashMap<>();
        Map<String, Object> criteria = new LinkedHashMap<>();
        for (CategoryInfo c : offered) {
            String label = labels.get(c.id());
            ids.put(label, c.id());
            criteria.put(label, description(c.hint(), examplesById.getOrDefault(c.id(), List.of())));
        }
        return new Options(ids, criteria);
    }

    private static Map<String, Object> description(String hint, List<String> examples) {
        boolean hasHint = hint != null && !hint.isBlank();
        if (!hasHint && examples.isEmpty()) {
            return null;
        }
        Map<String, Object> value = new LinkedHashMap<>();
        if (hasHint) {
            value.put("what", hint.trim());
        }
        if (!examples.isEmpty()) {
            value.put("examples", examples);
        }
        return value;
    }

    /**
     * The examples of {@code kind} per category, in the order given: each cut at {@value #MAX_EXAMPLE_LENGTH}
     * characters, distinct ignoring case, at most {@value #MAX_EXAMPLES}.
     */
    static Map<Long, List<String>> examples(List<Example> examples, TransactionKind kind) {
        Map<Long, LinkedHashMap<String, String>> byCategory = new HashMap<>();
        for (Example e : examples) {
            if (e.kind() != kind || e.text() == null || e.text().isBlank()) {
                continue;
            }
            LinkedHashMap<String, String> texts =
                    byCategory.computeIfAbsent(e.categoryId(), k -> new LinkedHashMap<>());
            if (texts.size() < MAX_EXAMPLES) {
                String text = cut(e.text().trim(), MAX_EXAMPLE_LENGTH);
                texts.putIfAbsent(text.toLowerCase(Locale.ROOT), text);
            }
        }
        Map<Long, List<String>> result = new HashMap<>();
        byCategory.forEach((id, texts) -> result.put(id, List.copyOf(texts.values())));
        return result;
    }

    // --- Request ---

    /**
     * One row's request: the row (description, counterparty, amount, direction and merchant type when known; no date,
     * balance, account or user data), the category Choice and the companion "fits" Noul, which carries the same category list.
     */
    static JevRequest request(String model, Row row, Options options) {
        Map<String, Object> transaction = new LinkedHashMap<>();
        if (row.description() != null && !row.description().isBlank()) {
            transaction.put("description", cut(row.description().trim(), MAX_DESCRIPTION));
        }
        if (row.counterparty() != null && !row.counterparty().isBlank()) {
            transaction.put("counterparty", row.counterparty().trim());
        }
        transaction.put("amount", amount(row.amount(), row.currency()));
        transaction.put("direction", row.kind() == TransactionKind.INCOME ? "money in" : "money out");
        if (row.merchantType() != null && !row.merchantType().isBlank()) {
            // A fact from the statement (the card network's merchant type) the model may not know from the name alone.
            transaction.put(MERCHANT_TYPE, row.merchantType().trim());
        }

        Map<String, JevRequest.Question> questions = new LinkedHashMap<>();
        questions.put(CATEGORY, new JevRequest.Question("choice", CATEGORY_INSTRUCTIONS, options.criteria()));
        // Questions are answered independently: without the list the Noul cannot tell whether any category fits.
        Map<String, Object> fitsInstructions = new LinkedHashMap<>();
        fitsInstructions.put("question", FITS_INSTRUCTIONS);
        fitsInstructions.put("my_categories", options.criteria());
        Map<String, Object> fits = new LinkedHashMap<>();
        fits.put("true", FITS_TRUE);
        fits.put("false", FITS_FALSE);
        questions.put(FITS, new JevRequest.Question("noul", fitsInstructions, fits));
        return new JevRequest(model, Map.of("transaction", transaction), questions);
    }

    /** The absolute amount in the currency's minor unit with its code, e.g. {@code 12.99 EUR}. */
    static String amount(BigDecimal amount, String currency) {
        return Money.display(amount.abs(), currency).toPlainString() + " " + currency;
    }

    // --- Answers ---

    /**
     * The truth table: "fits" at least {@value #FIT_YES} and the top choice's probability at least {@value
     * #MIN_TOP_PROBABILITY} → the top choice; otherwise no category. Alternatives: the next picks of at least {@value
     * #MIN_ALTERNATIVE}, highest first, at most {@value #MAX_ALTERNATIVES}, without the suggested category (with the
     * top choice when none is suggested).
     *
     * @throws JevException ({@code ERROR}) if either answer is missing, a refusal or of another type, or the choice is
     *     not among the options
     */
    static Outcome read(JevAnswer answer, Options options) {
        JevAnswer.Result category =
                answer.answers() == null ? null : answer.answers().get(CATEGORY);
        JevAnswer.Result fits =
                answer.answers() == null ? null : answer.answers().get(FITS);
        if (category == null || fits == null || !"choice".equals(category.type()) || !"noul".equals(fits.type())) {
            // Missing, a refusal, or not the type asked for.
            throw new JevException(JevException.Kind.ERROR, "Jev did not answer the question");
        }
        if (category.choice() == null || !options.ids().containsKey(category.choice())) {
            throw new JevException(JevException.Kind.ERROR, "Jev chose a category that was not offered");
        }
        if (fits.noul() == null) {
            throw new JevException(JevException.Kind.ERROR, "Jev's answer had no \"fits\" probability");
        }
        Map<String, Double> probabilities = category.probabilities() == null ? Map.of() : category.probabilities();
        Long top = options.ids().get(category.choice());
        double topProbability = probabilities.getOrDefault(category.choice(), 0.0);
        double fit = fits.noul();
        boolean suggested = fit >= FIT_YES && topProbability >= MIN_TOP_PROBABILITY;
        boolean unsure = !(fit >= FIT_YES && topProbability >= SURE);

        // Highest first; equal probabilities in the order the options were offered.
        Map<String, Integer> order = new HashMap<>();
        for (String label : options.ids().keySet()) {
            order.put(label, order.size());
        }
        List<SuggestionAlternative> alternatives = probabilities.entrySet().stream()
                .filter(e -> options.ids().containsKey(e.getKey()) && e.getValue() >= MIN_ALTERNATIVE)
                .filter(e -> !suggested || !options.ids().get(e.getKey()).equals(top))
                .sorted(Comparator.comparing((Map.Entry<String, Double> e) -> e.getValue())
                        .reversed()
                        .thenComparing(e -> order.get(e.getKey())))
                .limit(MAX_ALTERNATIVES)
                .map(e -> new SuggestionAlternative(options.ids().get(e.getKey()), probability(e.getValue())))
                .toList();
        if (suggested) {
            return new Outcome(
                    top, SuggestionSource.JEV, probability(topProbability), probability(fit), alternatives, unsure);
        }
        return new Outcome(null, SuggestionSource.NONE, null, probability(fit), alternatives, unsure);
    }

    /** 0..1 with 4 decimals, as stored. */
    static BigDecimal probability(double p) {
        double clamped = Math.max(0.0, Math.min(1.0, p));
        return BigDecimal.valueOf(clamped).setScale(4, RoundingMode.HALF_UP);
    }

    private static String cut(String text, int max) {
        return text.length() > max ? text.substring(0, max).trim() : text;
    }
}
