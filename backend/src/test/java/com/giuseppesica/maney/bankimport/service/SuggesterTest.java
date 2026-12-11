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
import java.util.List;
import org.junit.jupiter.api.Test;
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
}
