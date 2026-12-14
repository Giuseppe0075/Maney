package com.giuseppesica.maney.bankimport.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.giuseppesica.maney.bankimport.model.SuggestionAlternative;
import com.giuseppesica.maney.bankimport.model.SuggestionSource;
import com.giuseppesica.maney.bankimport.service.JevQuestions.CategoryInfo;
import com.giuseppesica.maney.bankimport.service.JevQuestions.Example;
import com.giuseppesica.maney.bankimport.service.JevQuestions.Options;
import com.giuseppesica.maney.bankimport.service.JevQuestions.Outcome;
import com.giuseppesica.maney.bankimport.service.JevQuestions.Usage;
import com.giuseppesica.maney.ledger.model.TransactionKind;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class JevQuestionsTest {

    private static final TransactionKind EXPENSE = TransactionKind.EXPENSE;
    private static final TransactionKind INCOME = TransactionKind.INCOME;

    private static CategoryInfo top(long id, String name) {
        return new CategoryInfo(id, name, null, null);
    }

    // --- Labels ---

    @Test
    void subcategoriesAreLabelledWithTheirParentAndEqualLabelsAreNumbered() {
        List<CategoryInfo> categories = List.of(
                top(1, "Casa"),
                new CategoryInfo(2L, "Bollette", 1L, null),
                // A top-level category whose name reads like the subcategory above.
                top(3, "casa / bollette"),
                top(4, "Casa / Bollette"));

        assertThat(JevQuestions.labels(categories))
                .containsEntry(1L, "Casa")
                .containsEntry(2L, "Casa / Bollette")
                .containsEntry(3L, "casa / bollette (2)")
                .containsEntry(4L, "Casa / Bollette (3)");
    }

    // --- Options ---

    @Test
    void optionsLeaveOutCategoriesUsedOnlyByTheOtherKindAndPutTheMostUsedFirst() {
        List<CategoryInfo> categories =
                List.of(top(1, "Stipendio"), top(2, "Spesa"), top(3, "Regali"), top(4, "Altro"), top(5, "Abbonamenti"));
        List<Usage> usage = List.of(
                new Usage(1L, INCOME, 12),
                new Usage(2L, EXPENSE, 40),
                new Usage(3L, EXPENSE, 2),
                new Usage(3L, INCOME, 5),
                new Usage(5L, EXPENSE, 9));

        Options expense = JevQuestions.options(categories, usage, List.of(), EXPENSE);
        Options income = JevQuestions.options(categories, usage, List.of(), INCOME);

        // Spesa 40, Abbonamenti 9, Regali 2, then the unused Altro; Stipendio is income only.
        assertThat(expense.ids().keySet()).containsExactly("Spesa", "Abbonamenti", "Regali", "Altro");
        assertThat(expense.ids()).containsEntry("Spesa", 2L);
        // Stipendio 12, Regali 5, then the unused Altro.
        assertThat(income.ids().keySet()).containsExactly("Stipendio", "Regali", "Altro");
    }

    @Test
    void unusedCategoriesAreOrderedByLabel() {
        Options options = JevQuestions.options(
                List.of(top(1, "viaggi"), top(2, "Auto"), top(3, "Sport")), List.of(), List.of(), EXPENSE);

        assertThat(options.ids().keySet()).containsExactly("Auto", "Sport", "viaggi");
    }

    @Test
    void atMost255OptionsAreOfferedDroppingTheLeastUsed() {
        List<CategoryInfo> categories = new ArrayList<>();
        List<Usage> usage = new ArrayList<>();
        for (long id = 1; id <= 300; id++) {
            categories.add(top(id, "Category " + id));
            usage.add(new Usage(id, EXPENSE, id));
        }

        Options options = JevQuestions.options(categories, usage, List.of(), EXPENSE);

        assertThat(options.ids()).hasSize(255);
        assertThat(options.ids().values()).first().isEqualTo(300L);
        assertThat(options.ids().values()).doesNotContain(45L).contains(46L);
    }

    @Test
    void anOptionCarriesItsHintAndExamplesOrNothing() {
        List<CategoryInfo> categories = List.of(
                new CategoryInfo(1L, "Abbonamenti", null, " streaming and app subscriptions "),
                top(2, "Spesa"),
                top(3, "Regali"));
        List<Example> examples = List.of(
                new Example(1L, EXPENSE, "Spotify"),
                new Example(1L, EXPENSE, "Netflix"),
                new Example(2L, EXPENSE, "Esselunga"),
                // Another kind: not an example for expenses.
                new Example(3L, INCOME, "Nonna"));

        Options options = JevQuestions.options(categories, List.of(), examples, EXPENSE);

        assertThat(options.criteria())
                .containsEntry(
                        "Abbonamenti",
                        Map.of("what", "streaming and app subscriptions", "examples", List.of("Spotify", "Netflix")))
                .containsEntry("Spesa", Map.of("examples", List.of("Esselunga")))
                .containsEntry("Regali", null);
    }

    @Test
    void examplesAreDistinctIgnoringCaseCutAndAtMostFive() {
        String longText = "A".repeat(100);
        List<Example> examples = List.of(
                new Example(1L, EXPENSE, "Esselunga"),
                new Example(1L, EXPENSE, "ESSELUNGA"),
                new Example(1L, EXPENSE, "  "),
                new Example(1L, EXPENSE, "Coop"),
                new Example(1L, EXPENSE, longText),
                new Example(1L, EXPENSE, "Lidl"),
                new Example(1L, EXPENSE, "Carrefour"),
                new Example(1L, EXPENSE, "Conad"));

        List<String> result = JevQuestions.examples(examples, EXPENSE).get(1L);

        assertThat(result).containsExactly("Esselunga", "Coop", "A".repeat(80), "Lidl", "Carrefour");
    }

    // --- Request ---

    @Test
    void theRequestSendsOnlyTheRowsTextAmountAndDirection() {
        Options options = JevQuestions.options(List.of(top(1, "Spesa")), List.of(), List.of(), EXPENSE);

        JevRequest request = JevQuestions.request(
                "jev-latest",
                new JevQuestions.Row("x".repeat(400), "  ", new BigDecimal("-12.5"), "EUR", EXPENSE),
                options);

        assertThat(request.model()).isEqualTo("jev-latest");
        @SuppressWarnings("unchecked")
        Map<String, Object> transaction = (Map<String, Object>) request.state().get("transaction");
        assertThat(transaction)
                .containsOnlyKeys("description", "amount", "direction")
                .containsEntry("description", "x".repeat(300))
                .containsEntry("amount", "12.50 EUR")
                .containsEntry("direction", "money out");
        assertThat(request.questions().keySet()).containsExactly("category", "fits");
        assertThat(request.questions().get("category").type()).isEqualTo("choice");
        assertThat(request.questions().get("category").criteria()).containsOnlyKeys("Spesa");
        JevRequest.Question fits = request.questions().get("fits");
        assertThat(fits.type()).isEqualTo("noul");
        // The Noul sees the same categories as the Choice: questions are answered independently.
        assertThat(fits.instructions())
                .isEqualTo(Map.of(
                        "question",
                        "Does `transaction` belong to one of my categories?",
                        "my_categories",
                        request.questions().get("category").criteria()));
        assertThat(fits.criteria())
                .isEqualTo(Map.of(
                        "true", "One of my categories is for this kind of spending or income",
                        "false", "None of my categories is for this kind of spending or income"));
    }

    @Test
    void anIncomeIsMoneyIn() {
        Options options = JevQuestions.options(List.of(top(1, "Stipendio")), List.of(), List.of(), INCOME);

        JevRequest request = JevQuestions.request(
                "jev-latest",
                new JevQuestions.Row("Salary", "ACME", new BigDecimal("2000.0000"), "EUR", INCOME),
                options);

        assertThat(request.state().get("transaction"))
                .isEqualTo(Map.of(
                        "description",
                        "Salary",
                        "counterparty",
                        "ACME",
                        "amount",
                        "2000.00 EUR",
                        "direction",
                        "money in"));
    }

    @Test
    void theMerchantTypeIsSentWhenTheStatementHasIt() {
        Options options = JevQuestions.options(List.of(top(1, "Spesa")), List.of(), List.of(), EXPENSE);

        JevRequest request = JevQuestions.request(
                "jev-latest",
                new JevQuestions.Row(
                        "CORNER MARKET", null, new BigDecimal("-5.70"), "EUR", EXPENSE, "Grocery stores, supermarkets"),
                options);

        assertThat(request.state().get("transaction"))
                .isEqualTo(Map.of(
                        "description",
                        "CORNER MARKET",
                        "amount",
                        "5.70 EUR",
                        "direction",
                        "money out",
                        "merchant_type",
                        "Grocery stores, supermarkets"));
    }

    // --- Answers ---

    private static final Options FOUR = new Options(
            orderedIds("Spesa", 1L, "Mangiate e Bevute", 2L, "Regali", 3L, "Altro", 4L), new LinkedHashMap<>());

    private static Map<String, Long> orderedIds(Object... pairs) {
        Map<String, Long> ids = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            ids.put((String) pairs[i], (Long) pairs[i + 1]);
        }
        return ids;
    }

    private static JevAnswer answer(String choice, Map<String, Double> probabilities, Double fit) {
        Map<String, JevAnswer.Result> answers = new LinkedHashMap<>();
        answers.put("category", new JevAnswer.Result("choice", choice, probabilities, null));
        if (fit != null) {
            answers.put("fits", new JevAnswer.Result("noul", null, Map.of(), fit));
        }
        return new JevAnswer("jev-1.14.0", answers);
    }

    private static SuggestionAlternative alternative(long id, String probability) {
        return new SuggestionAlternative(id, new BigDecimal(probability));
    }

    @Test
    void aConfidentAnswerThatFitsSuggestsTheTopChoice() {
        Outcome outcome = JevQuestions.read(
                answer("Spesa", Map.of("Spesa", 0.80, "Mangiate e Bevute", 0.12, "Regali", 0.05, "Altro", 0.03), 0.95),
                FOUR);

        assertThat(outcome.categoryId()).isEqualTo(1L);
        assertThat(outcome.source()).isEqualTo(SuggestionSource.JEV);
        assertThat(outcome.unsure()).isFalse();
        assertThat(outcome.probability()).isEqualByComparingTo("0.80");
        assertThat(outcome.fit()).isEqualByComparingTo("0.95");
        // Without the suggested category; Altro is below 0.05.
        assertThat(outcome.alternatives()).containsExactly(alternative(2, "0.1200"), alternative(3, "0.0500"));
    }

    @Test
    void theThresholdsThemselvesAreEnough() {
        Outcome outcome =
                JevQuestions.read(answer("Spesa", Map.of("Spesa", 0.35, "Regali", 0.33, "Altro", 0.32), 0.70), FOUR);

        assertThat(outcome.source()).isEqualTo(SuggestionSource.JEV);
        assertThat(outcome.categoryId()).isEqualTo(1L);
        // A weak pick is pre-filled but unsure.
        assertThat(outcome.unsure()).isTrue();
    }

    @Test
    void aRowIsSureOnlyWhenFitAndProbabilityReach070() {
        assertThat(JevQuestions.read(answer("Spesa", Map.of("Spesa", 0.70), 0.70), FOUR)
                        .unsure())
                .isFalse();
        Outcome weakPick = JevQuestions.read(answer("Spesa", Map.of("Spesa", 0.69), 0.99), FOUR);
        assertThat(weakPick.source()).isEqualTo(SuggestionSource.JEV);
        assertThat(weakPick.unsure()).isTrue();
        assertThat(JevQuestions.read(answer("Spesa", Map.of("Spesa", 0.99), 0.69), FOUR)
                        .unsure())
                .isTrue();
    }

    @Test
    void whenNothingFitsNoCategoryIsSuggestedButTheGuessesAreKept() {
        Outcome outcome = JevQuestions.read(
                answer("Spesa", Map.of("Spesa", 0.90, "Mangiate e Bevute", 0.06, "Regali", 0.04), 0.29), FOUR);

        assertThat(outcome.categoryId()).isNull();
        assertThat(outcome.source()).isEqualTo(SuggestionSource.NONE);
        assertThat(outcome.probability()).isNull();
        assertThat(outcome.fit()).isEqualByComparingTo("0.29");
        assertThat(outcome.unsure()).isTrue();
        assertThat(outcome.alternatives()).containsExactly(alternative(1, "0.9000"), alternative(2, "0.0600"));
    }

    @Test
    void aFitJustBelowYesIsOnlyAGuessEvenForASureChoice() {
        Outcome outcome = JevQuestions.read(answer("Spesa", Map.of("Spesa", 0.96, "Regali", 0.04), 0.69), FOUR);

        assertThat(outcome.categoryId()).isNull();
        assertThat(outcome.source()).isEqualTo(SuggestionSource.NONE);
        assertThat(outcome.probability()).isNull();
        assertThat(outcome.fit()).isEqualByComparingTo("0.69");
        assertThat(outcome.alternatives()).containsExactly(alternative(1, "0.9600"));
    }

    @Test
    void anUnsureTopChoiceIsOnlyAGuess() {
        Outcome outcome = JevQuestions.read(
                answer(
                        "Mangiate e Bevute",
                        Map.of("Mangiate e Bevute", 0.34, "Spesa", 0.33, "Regali", 0.2, "Altro", 0.13),
                        0.9),
                FOUR);

        assertThat(outcome.categoryId()).isNull();
        assertThat(outcome.source()).isEqualTo(SuggestionSource.NONE);
        assertThat(outcome.probability()).isNull();
        assertThat(outcome.fit()).isEqualByComparingTo("0.9");
        assertThat(outcome.unsure()).isTrue();
        // The top choice included, at most 3.
        assertThat(outcome.alternatives())
                .containsExactly(alternative(2, "0.3400"), alternative(1, "0.3300"), alternative(3, "0.2000"));
    }

    @Test
    void equalProbabilitiesKeepTheOptionsOrder() {
        Outcome outcome =
                JevQuestions.read(answer("Altro", Map.of("Altro", 0.25, "Regali", 0.25, "Spesa", 0.25), 0.9), FOUR);

        assertThat(outcome.alternatives())
                .extracting(SuggestionAlternative::categoryId)
                .containsExactly(1L, 3L, 4L);
    }

    @Test
    void aChoiceNotAmongTheOptionsIsAFailure() {
        assertThatThrownBy(() -> JevQuestions.read(answer("Viaggi", Map.of("Viaggi", 0.9), 0.9), FOUR))
                .isInstanceOfSatisfying(
                        JevException.class, e -> assertThat(e.kind()).isEqualTo(JevException.Kind.ERROR));
    }

    @Test
    void aRefusalIsAFailure() {
        JevAnswer refusal = new JevAnswer(
                "jev-1.14.0",
                Map.of(
                        "category", new JevAnswer.Result("refusal", null, Map.of(), null),
                        "fits", new JevAnswer.Result("noul", null, Map.of(), 0.9)));

        assertThatThrownBy(() -> JevQuestions.read(refusal, FOUR))
                .isInstanceOf(JevException.class)
                .hasMessage("Jev did not answer the question");
    }

    @Test
    void anAnswerWithoutTheFitIsAFailure() {
        assertThatThrownBy(() -> JevQuestions.read(answer("Spesa", Map.of("Spesa", 0.9), null), FOUR))
                .isInstanceOf(JevException.class);
    }
}
