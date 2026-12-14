package com.giuseppesica.maney.bankimport.service;

import static com.giuseppesica.maney.ledger.model.TransactionKind.EXPENSE;
import static com.giuseppesica.maney.ledger.model.TransactionKind.INCOME;
import static com.giuseppesica.maney.ledger.model.TransactionKind.TRANSFER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.giuseppesica.maney.bankimport.model.RuleMatch;
import com.giuseppesica.maney.bankimport.model.SuggestionSource;
import com.giuseppesica.maney.bankimport.service.Suggester.HistoryEntry;
import com.giuseppesica.maney.bankimport.service.Suggester.OtherAccount;
import com.giuseppesica.maney.bankimport.service.Suggester.Rule;
import com.giuseppesica.maney.bankimport.service.Suggester.Suggestion;
import com.giuseppesica.maney.common.exception.BadRequestException;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class SuggesterTest {

    private static final BigDecimal OUT = new BigDecimal("-12.30");
    private static final BigDecimal IN = new BigDecimal("12.30");
    private static final long GROCERIES = 1;
    private static final long SHOPPING = 2;
    private static final long RESTAURANTS = 3;
    private static final long REFUNDS = 4;

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "AMZN Mktp IT*2K4L51234|amzn mktp it",
                "Esselunga 123 Milano|esselunga milano",
                "PayPal *Netflix|paypal netflix",
                "Top-Up by *1234|top up by",
                "  Caffè   Rossi, s.r.l.  |caffè rossi s r l"
            })
    void normalizesMerchantText(String text, String expected) {
        assertThat(Merchant.normalize(text)).isEqualTo(expected);
    }

    @Test
    void aRuleBeatsHistoryAndTheFirstMatchingRuleWins() {
        Suggester suggester = new Suggester(
                List.of(
                        new Rule(10L, "esselunga", RuleMatch.CONTAINS, GROCERIES, null),
                        new Rule(11L, "esse", RuleMatch.CONTAINS, SHOPPING, null)),
                List.of(new HistoryEntry("Esselunga", RESTAURANTS, EXPENSE)),
                List.of());

        assertThat(suggester.suggest("ESSELUNGA MILANO 12", null, OUT))
                .isEqualTo(new Suggestion(EXPENSE, GROCERIES, SuggestionSource.RULE, 10L, null));
    }

    @Test
    void aRuleOnlyMatchesRowsOfItsKind() {
        Suggester suggester = new Suggester(
                List.of(
                        new Rule(10L, "amazon", RuleMatch.CONTAINS, SHOPPING, EXPENSE),
                        new Rule(11L, "amazon", RuleMatch.CONTAINS, REFUNDS, INCOME)),
                List.of(),
                List.of());

        assertThat(suggester.suggest("Amazon.it*AB12CD", null, OUT).categoryId())
                .isEqualTo(SHOPPING);
        assertThat(suggester.suggest("Amazon.it*AB12CD", null, IN).categoryId()).isEqualTo(REFUNDS);
    }

    @Test
    void rulesCompareCaseInsensitivelyAndAfterNormalization() {
        Suggester suggester = new Suggester(
                List.of(
                        new Rule(1L, "netflix.com", RuleMatch.EQUALS, SHOPPING, null),
                        new Rule(2L, "amzn mktp it", RuleMatch.CONTAINS, SHOPPING, null),
                        new Rule(3L, "^bar\\s+\\d+$", RuleMatch.REGEX, RESTAURANTS, null)),
                List.of(),
                List.of());

        assertThat(suggester.suggest("NETFLIX.COM", null, OUT).ruleId()).isEqualTo(1L);
        assertThat(suggester.suggest("Netflix.com*99", null, OUT).ruleId()).isEqualTo(1L);
        assertThat(suggester.suggest("AMZN Mktp IT*2K4L5", null, OUT).ruleId()).isEqualTo(2L);
        assertThat(suggester.suggest("BAR 12", null, OUT).ruleId()).isEqualTo(3L);
        assertThat(suggester.suggest("Bar dello sport", null, OUT).source()).isEqualTo(SuggestionSource.NONE);
        // An EQUALS rule also matches the counterparty alone.
        assertThat(suggester.suggest("Pagamento carta", "Netflix.com", OUT).ruleId())
                .isEqualTo(1L);
    }

    @Test
    void historyUsesTheMostRecentTransactionSharingTheMerchant() {
        Suggester suggester = new Suggester(
                List.of(),
                // Newest first.
                List.of(
                        new HistoryEntry("Spesa Esselunga", GROCERIES, EXPENSE),
                        new HistoryEntry("Esselunga", SHOPPING, EXPENSE),
                        new HistoryEntry("Esselunga", REFUNDS, INCOME)),
                List.of());

        assertThat(suggester.suggest("ESSELUNGA *4521", null, OUT))
                .isEqualTo(new Suggestion(EXPENSE, GROCERIES, SuggestionSource.HISTORY, null, null));
        assertThat(suggester.suggest("ESSELUNGA *4521", null, IN).categoryId()).isEqualTo(REFUNDS);
        // Whole words only: "esse" is not "esselunga".
        assertThat(suggester.suggest("ESSE", null, OUT).source()).isEqualTo(SuggestionSource.NONE);
    }

    @Test
    void namingAnotherAccountOrATopUpSuggestsATransfer() {
        Suggester suggester = new Suggester(
                List.of(new Rule(1L, "trade", RuleMatch.CONTAINS, SHOPPING, null)),
                List.of(),
                List.of(new OtherAccount(7L, "Trade Republic"), new OtherAccount(8L, "Trade")));

        assertThat(suggester.suggest("To Trade Republic", null, OUT))
                .isEqualTo(new Suggestion(TRANSFER, null, SuggestionSource.NONE, null, 7L));
        assertThat(suggester
                        .suggest("Bonifico a TRADE REPUBLIC GMBH", null, OUT)
                        .transferAccountId())
                .isEqualTo(7L);
        assertThat(suggester.suggest("Top-Up by *1234", null, IN))
                .isEqualTo(new Suggestion(TRANSFER, null, SuggestionSource.NONE, null, null));
        assertThat(suggester.suggest("Ricarica carta", null, IN).kind()).isEqualTo(TRANSFER);
        assertThat(suggester.suggest("Esselunga", null, OUT).kind()).isEqualTo(EXPENSE);
        assertThat(suggester.suggest("Stipendio", null, IN).kind()).isEqualTo(INCOME);
    }

    @Test
    void anInvalidRegularExpressionIsABadRequest() {
        assertThatThrownBy(() -> new RuleMatcher("([", RuleMatch.REGEX)).isInstanceOf(BadRequestException.class);
    }

    @Test
    void backReferencesAreRejected() {
        for (String pattern : new String[] {"(a+)+\\1b", "(?<x>a)\\k<x>", "(a)\\2"}) {
            assertThatThrownBy(() -> new RuleMatcher(pattern, RuleMatch.REGEX))
                    .as(pattern)
                    .isInstanceOf(BadRequestException.class)
                    .hasMessageContaining("Back-references");
        }
        // An escaped backslash followed by a digit is a literal, not a back-reference.
        assertThat(new RuleMatcher("a\\\\1", RuleMatch.REGEX).matches("x a\\1 y"))
                .isTrue();
    }

    @Test
    @Timeout(5)
    void aCatastrophicRegularExpressionGivesUpQuickly() {
        String text = "a".repeat(5_000);
        // "(a+)+b" is memoized by the JDK and simply fails fast; the others backtrack exponentially without the budget.
        for (String pattern : new String[] {"(a+)+b", "(.*){1,32000}[bc]", "(.*a){20}x", "(.*){1,32000}x"}) {
            RuleMatcher matcher = new RuleMatcher(pattern, RuleMatch.REGEX);
            long started = System.nanoTime();
            try {
                assertThat(matcher.matches(text)).as(pattern).isFalse();
            } catch (RuleMatcher.TooSlowException expected) {
                // gave up: counts as no match
            }
            assertThat(Duration.ofNanos(System.nanoTime() - started))
                    .as(pattern)
                    .isLessThan(Duration.ofSeconds(1));
        }
        assertThatThrownBy(() -> new RuleMatcher("(.*a){20}x", RuleMatch.REGEX).matches(text))
                .isInstanceOf(RuleMatcher.TooSlowException.class);
        // Only the first 500 characters are looked at.
        assertThat(new RuleMatcher("tail$", RuleMatch.REGEX).matches("x".repeat(600) + "tail"))
                .isFalse();
    }

    @Test
    @Timeout(5)
    void aSlowRuleIsSkippedForTheRestOfTheFileAndReported() {
        Suggester suggester = new Suggester(
                List.of(
                        new Rule(1L, "(.*a){20}x", RuleMatch.REGEX, SHOPPING, null),
                        new Rule(2L, "aaaa", RuleMatch.CONTAINS, GROCERIES, null)),
                List.of(),
                List.of());
        String slow = "a".repeat(5_000);

        assertThat(suggester.suggest(3, slow, null, OUT).categoryId()).isEqualTo(GROCERIES);
        assertThat(suggester.suggest(4, slow, null, OUT).categoryId()).isEqualTo(GROCERIES);

        assertThat(suggester.slowRules())
                .extracting(s -> s.rule().id(), Suggester.SlowRule::row)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(1L, 3L));
    }

    @Test
    void aLongMerchantIsCutAtAWordTo255Characters() {
        String description = "word ".repeat(80) + "end";
        String key = Merchant.key(description, null);
        assertThat(key)
                .hasSizeLessThanOrEqualTo(Merchant.MAX_KEY)
                .endsWith("word")
                .doesNotEndWith(" ");
        assertThat(Merchant.key("x".repeat(300), null)).hasSize(Merchant.MAX_KEY);
    }

    @Test
    void anOwnAccountsIbanMakesATransferToThatAccountBeforeAnyName() {
        Suggester suggester = new Suggester(
                List.of(new Rule(10L, "mario", RuleMatch.CONTAINS, GROCERIES, null)),
                List.of(),
                List.of(
                        new OtherAccount(7L, "Revolut", "IT02A0366901600123456789012"),
                        new OtherAccount(8L, "Mario Rossi", null)));

        // The counterparty's IBAN.
        assertThat(suggester.suggest(
                        2,
                        "Outgoing transfer for Mario Rossi",
                        "Mario Rossi",
                        "IT02A0366901600123456789012",
                        OUT,
                        null))
                .isEqualTo(new Suggestion(TRANSFER, null, SuggestionSource.NONE, null, 7L));
        // An IBAN in the description.
        assertThat(suggester.suggest(3, "Bonifico a IT02A0366901600123456789012", null, null, OUT, null))
                .isEqualTo(new Suggestion(TRANSFER, null, SuggestionSource.NONE, null, 7L));
        // Another IBAN: the name match and the rules go on as before.
        assertThat(suggester.suggest(4, "Payment", "Mario Rossi", "IT40S0542811101000000123456", OUT, null))
                .isEqualTo(new Suggestion(TRANSFER, null, SuggestionSource.NONE, null, 8L));
    }

    @Test
    void aTransferHintMakesATransferWithNoAccountUnlessARuleOrAnOwnAccountMatches() {
        Suggester suggester = new Suggester(
                List.of(new Rule(10L, "bonus", RuleMatch.CONTAINS, REFUNDS, INCOME)),
                List.of(new HistoryEntry("Apple Pay deposit", GROCERIES, INCOME)),
                List.of(new OtherAccount(7L, "Revolut", "IT02A0366901600123456789012")));

        // The hint beats history and the sign.
        assertThat(suggester.suggest(2, "Apple Pay deposit", null, null, IN, StatementRow.KindHint.TRANSFER))
                .isEqualTo(new Suggestion(TRANSFER, null, SuggestionSource.NONE, null, null));
        assertThat(suggester.suggest(3, "Apple Pay deposit", null, null, IN, null))
                .isEqualTo(new Suggestion(INCOME, GROCERIES, SuggestionSource.HISTORY, null, null));
        // A rule the user saved beats the hint (and the top-up words).
        assertThat(suggester.suggest(4, "Ricarica bonus", null, null, IN, StatementRow.KindHint.TRANSFER))
                .isEqualTo(new Suggestion(INCOME, REFUNDS, SuggestionSource.RULE, 10L, null));
        // An own account beats both.
        assertThat(suggester.suggest(5, "Ricarica bonus da Revolut", null, null, IN, StatementRow.KindHint.TRANSFER))
                .isEqualTo(new Suggestion(TRANSFER, null, SuggestionSource.NONE, null, 7L));
    }
}
